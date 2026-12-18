#include <linux/input.h>
#include <linux/uinput.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <fcntl.h>
#include <unistd.h>
#include <poll.h>
#include <errno.h>
#include <cstring>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <thread>
#include <atomic>

#define VIRTUAL_SLOT 10
#define TRACKING_ID  1001
#define HEARTBEAT_MS 8000

static int real_fd = -1;
static int uinput_fd = -1;
static int listen_fd = -1;
static std::atomic<bool> running{true};
static std::atomic<int> aim_x{0}, aim_y{0};
static std::atomic<int> aim_cmd{0};
static std::atomic<long> last_cmd_ms{0};

static long now_ms() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1000L + ts.tv_nsec / 1000000L;
}

static int find_touchscreen() {
    for (int i = 0; i < 32; i++) {
        char path[64];
        snprintf(path, sizeof(path), "/dev/input/event%d", i);
        int fd = open(path, O_RDWR | O_NONBLOCK);
        if (fd < 0) continue;

        unsigned long absbits[(ABS_MAX / (8 * sizeof(unsigned long))) + 1] = {0};
        if (ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(absbits)), absbits) < 0) {
            close(fd); continue;
        }
        auto test_bit = [&](int bit) -> bool {
            return (absbits[bit / (8 * sizeof(unsigned long))] >>
                    (bit % (8 * sizeof(unsigned long)))) & 1;
        };
        if (test_bit(ABS_MT_POSITION_X) && test_bit(ABS_MT_POSITION_Y)) {
            unsigned long propbits[(INPUT_PROP_MAX / (8 * sizeof(unsigned long))) + 1] = {0};
            if (ioctl(fd, EVIOCGPROP(sizeof(propbits)), propbits) == 0) {
                bool direct = (propbits[INPUT_PROP_DIRECT / (8 * sizeof(unsigned long))] >>
                               (INPUT_PROP_DIRECT % (8 * sizeof(unsigned long)))) & 1;
                if (direct) {
                    fprintf(stderr, "TOUCH_HELPER found %s\n", path);
                    return fd;
                }
            }
        }
        close(fd);
    }
    return -1;
}

static int setup_uinput(int real_fd) {
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) {
        fprintf(stderr, "TOUCH_HELPER uinput open failed errno=%d\n", errno);
        return -1;
    }

    ioctl(fd, UI_SET_EVBIT, EV_KEY);
    ioctl(fd, UI_SET_EVBIT, EV_ABS);
    ioctl(fd, UI_SET_EVBIT, EV_SYN);
    ioctl(fd, UI_SET_KEYBIT, BTN_TOUCH);

    ioctl(fd, UI_SET_ABSBIT, ABS_MT_SLOT);
    ioctl(fd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID);
    ioctl(fd, UI_SET_ABSBIT, ABS_MT_POSITION_X);
    ioctl(fd, UI_SET_ABSBIT, ABS_MT_POSITION_Y);

    struct input_absinfo absinfo;
    ioctl(real_fd, EVIOCGABS(ABS_MT_POSITION_X), &absinfo);
    struct uinput_abs_setup abs_setup = {};
    abs_setup.code = ABS_MT_POSITION_X;
    abs_setup.absinfo = absinfo;
    ioctl(fd, UI_ABS_SETUP, &abs_setup);

    ioctl(real_fd, EVIOCGABS(ABS_MT_POSITION_Y), &absinfo);
    abs_setup.code = ABS_MT_POSITION_Y;
    ioctl(fd, UI_ABS_SETUP, &abs_setup);

    struct uinput_setup usetup = {};
    strcpy(usetup.name, "touch_helper_virtual");
    usetup.id.bustype = BUS_VIRTUAL;
    usetup.id.vendor = 0x1234;
    usetup.id.product = 0x5678;
    usetup.id.version = 1;
    ioctl(fd, UI_DEV_SETUP, &usetup);
    ioctl(fd, UI_DEV_CREATE);
    return fd;
}

static bool write_ev(int fd, int type, int code, int value) {
    struct input_event ev = {};
    ev.type = type; ev.code = code; ev.value = value;
    ssize_t n = write(fd, &ev, sizeof(ev));
    if (n != sizeof(ev)) {
        fprintf(stderr, "TOUCH_HELPER write fail errno=%d type=%d code=%d\n", errno, type, code);
        return false;
    }
    return true;
}

static void emit_virtual_finger(int cmd, int x, int y) {
    if (uinput_fd < 0) return;

    if (cmd == 1) {
        write_ev(uinput_fd, EV_ABS, ABS_MT_SLOT, VIRTUAL_SLOT);
        write_ev(uinput_fd, EV_ABS, ABS_MT_TRACKING_ID, TRACKING_ID);
        write_ev(uinput_fd, EV_ABS, ABS_MT_POSITION_X, x);
        write_ev(uinput_fd, EV_ABS, ABS_MT_POSITION_Y, y);
        write_ev(uinput_fd, EV_KEY, BTN_TOUCH, 1);
        write_ev(uinput_fd, EV_SYN, SYN_REPORT, 0);
        fprintf(stderr, "TOUCH_HELPER DOWN %d %d\n", x, y);
    } else if (cmd == 2) {
        write_ev(uinput_fd, EV_ABS, ABS_MT_SLOT, VIRTUAL_SLOT);
        write_ev(uinput_fd, EV_ABS, ABS_MT_POSITION_X, x);
        write_ev(uinput_fd, EV_ABS, ABS_MT_POSITION_Y, y);
        write_ev(uinput_fd, EV_SYN, SYN_REPORT, 0);
        fprintf(stderr, "TOUCH_HELPER MOVE %d %d\n", x, y);
    } else if (cmd == 3) {
        write_ev(uinput_fd, EV_ABS, ABS_MT_SLOT, VIRTUAL_SLOT);
        write_ev(uinput_fd, EV_ABS, ABS_MT_TRACKING_ID, -1);
        write_ev(uinput_fd, EV_SYN, SYN_REPORT, 0);
        fprintf(stderr, "TOUCH_HELPER UP\n");
    }
}

static void network_thread(int port) {
    listen_fd = socket(AF_INET, SOCK_STREAM, 0);
    if (listen_fd < 0) {
        fprintf(stderr, "TOUCH_HELPER socket failed errno=%d\n", errno);
        return;
    }
    int opt = 1;
    setsockopt(listen_fd, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));

    struct sockaddr_in addr = {};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    addr.sin_port = htons(port);
    if (bind(listen_fd, (struct sockaddr*)&addr, sizeof(addr)) < 0) {
        fprintf(stderr, "TOUCH_HELPER bind failed errno=%d\n", errno);
        return;
    }
    listen(listen_fd, 1);
    fprintf(stderr, "TOUCH_HELPER listen on %d\n", port);

    int client = accept(listen_fd, nullptr, nullptr);
    if (client < 0) {
        fprintf(stderr, "TOUCH_HELPER accept failed\n");
        return;
    }
    fprintf(stderr, "TOUCH_HELPER client connected\n");

    char buf[128];
    std::string line;
    while (running) {
        int n = read(client, buf, sizeof(buf));
        if (n <= 0) break;
        for (int i = 0; i < n; i++) {
            if (buf[i] == '\n') {
                int cmd = 0, x = 0, y = 0;
                int got = sscanf(line.c_str(), "%d %d %d", &cmd, &x, &y);
                if (got >= 3) {
                    aim_cmd = cmd;
                    aim_x = x;
                    aim_y = y;
                } else if (got == 1) {
                    aim_cmd = cmd;
                }
                last_cmd_ms = now_ms();
                line.clear();
            } else {
                line += buf[i];
            }
        }
    }
    fprintf(stderr, "TOUCH_HELPER client closed\n");
    close(client);
}

int main(int argc, char** argv) {
    int port = 12345;
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--port") == 0 && i + 1 < argc) port = atoi(argv[i + 1]);
    }

    fprintf(stderr, "TOUCH_HELPER start port=%d uid=%d\n", port, getuid());

    real_fd = find_touchscreen();
    if (real_fd < 0) {
        fprintf(stderr, "TOUCH_HELPER no touchscreen\n");
        return 1;
    }

    int grab = ioctl(real_fd, EVIOCGRAB, 1);
    fprintf(stderr, "TOUCH_HELPER grab=%d errno=%d\n", grab, grab < 0 ? errno : 0);
    if (grab < 0) {
        close(real_fd);
        return 1;
    }

    uinput_fd = setup_uinput(real_fd);
    if (uinput_fd < 0) {
        ioctl(real_fd, EVIOCGRAB, 0);
        close(real_fd);
        return 1;
    }
    fprintf(stderr, "TOUCH_HELPER uinput ready\n");

    std::thread net(network_thread, port);
    net.detach();

    struct pollfd fds[1];
    fds[0].fd = real_fd;
    fds[0].events = POLLIN;

    struct input_event ev;
    bool synced = false;
    last_cmd_ms = now_ms();

    while (running) {
        int pr = poll(fds, 1, 8);
        if (pr > 0 && (fds[0].revents & POLLIN)) {
            while (read(real_fd, &ev, sizeof(ev)) == sizeof(ev)) {
                write(uinput_fd, &ev, sizeof(ev));
                if (ev.type == EV_SYN && ev.code == SYN_REPORT) synced = true;
            }
        }

        if (synced) {
            int cmd = aim_cmd.exchange(0);
            if (cmd != 0) {
                emit_virtual_finger(cmd, aim_x.load(), aim_y.load());
            }
            synced = false;
        }

        // heartbeat — если нет команд от Java 8 секунд, отпускаем тач
        if (now_ms() - last_cmd_ms.load() > HEARTBEAT_MS) {
            fprintf(stderr, "TOUCH_HELPER heartbeat timeout, releasing\n");
            break;
        }
    }

    ioctl(real_fd, EVIOCGRAB, 0);
    if (uinput_fd >= 0) close(uinput_fd);
    if (real_fd >= 0) close(real_fd);
    fprintf(stderr, "TOUCH_HELPER exit\n");
    return 0;
}
