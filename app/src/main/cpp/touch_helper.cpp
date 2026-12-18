#include <linux/input.h>
#include <linux/uinput.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <fcntl.h>
#include <unistd.h>
#include <poll.h>
#include <cstring>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <thread>
#include <atomic>

#define VIRTUAL_SLOT 10
#define TRACKING_ID  1001

static int real_fd = -1;
static int uinput_fd = -1;
static int listen_fd = -1;
static std::atomic<bool> running{true};
static std::atomic<int> aim_x{0}, aim_y{0};
static std::atomic<int> aim_cmd{0}; // 1=down,2=move,3=up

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
            return (absbits[bit / (8 * sizeof(unsigned long))] >> (bit % (8 * sizeof(unsigned long)))) & 1;
        };
        if (test_bit(ABS_MT_POSITION_X) && test_bit(ABS_MT_POSITION_Y)) {
            // проверяем INPUT_PROP_DIRECT (это именно тачскрин, а не тачпад)
            unsigned long propbits[(INPUT_PROP_MAX / (8 * sizeof(unsigned long))) + 1] = {0};
            if (ioctl(fd, EVIOCGPROP(sizeof(propbits)), propbits) == 0) {
                bool direct = (propbits[INPUT_PROP_DIRECT / (8 * sizeof(unsigned long))] >>
                               (INPUT_PROP_DIRECT % (8 * sizeof(unsigned long)))) & 1;
                if (direct) return fd;
            }
        }
        close(fd);
    }
    return -1;
}

static int setup_uinput(int real_fd) {
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) return -1;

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

static void emit(int fd, int type, int code, int value) {
    struct input_event ev = {};
    ev.type = type; ev.code = code; ev.value = value;
    write(fd, &ev, sizeof(ev));
}

static void emit_virtual_finger(int cmd, int x, int y) {
    if (uinput_fd < 0) return;

    if (cmd == 1) { // DOWN
        emit(uinput_fd, EV_ABS, ABS_MT_SLOT, VIRTUAL_SLOT);
        emit(uinput_fd, EV_ABS, ABS_MT_TRACKING_ID, TRACKING_ID);
        emit(uinput_fd, EV_ABS, ABS_MT_POSITION_X, x);
        emit(uinput_fd, EV_ABS, ABS_MT_POSITION_Y, y);
        emit(uinput_fd, EV_KEY, BTN_TOUCH, 1);
        emit(uinput_fd, EV_SYN, SYN_REPORT, 0);
    } else if (cmd == 2) { // MOVE
        emit(uinput_fd, EV_ABS, ABS_MT_SLOT, VIRTUAL_SLOT);
        emit(uinput_fd, EV_ABS, ABS_MT_POSITION_X, x);
        emit(uinput_fd, EV_ABS, ABS_MT_POSITION_Y, y);
        emit(uinput_fd, EV_SYN, SYN_REPORT, 0);
    } else if (cmd == 3) { // UP
        emit(uinput_fd, EV_ABS, ABS_MT_SLOT, VIRTUAL_SLOT);
        emit(uinput_fd, EV_ABS, ABS_MT_TRACKING_ID, -1);
        emit(uinput_fd, EV_SYN, SYN_REPORT, 0);
    }
}

static void network_thread(int port) {
    listen_fd = socket(AF_INET, SOCK_STREAM, 0);
    if (listen_fd < 0) return;
    int opt = 1;
    setsockopt(listen_fd, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));

    struct sockaddr_in addr = {};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    addr.sin_port = htons(port);
    if (bind(listen_fd, (struct sockaddr*)&addr, sizeof(addr)) < 0) return;
    listen(listen_fd, 1);

    int client = accept(listen_fd, nullptr, nullptr);
    if (client < 0) return;

    char buf[128];
    std::string line;
    while (running) {
        int n = read(client, buf, sizeof(buf));
        if (n <= 0) break;
        for (int i = 0; i < n; i++) {
            if (buf[i] == '\n') {
                int cmd, x, y;
                if (sscanf(line.c_str(), "%d %d %d", &cmd, &x, &y) >= 3) {
                    aim_cmd = cmd;
                    aim_x = x;
                    aim_y = y;
                } else if (sscanf(line.c_str(), "%d", &cmd) == 1) {
                    aim_cmd = cmd;
                }
                line.clear();
            } else {
                line += buf[i];
            }
        }
    }
    close(client);
}

int main(int argc, char** argv) {
    int port = 12345;
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--port") == 0 && i + 1 < argc) port = atoi(argv[i + 1]);
    }

    real_fd = find_touchscreen();
    if (real_fd < 0) { fprintf(stderr, "no touchscreen found\n"); return 1; }

    if (ioctl(real_fd, EVIOCGRAB, 1) < 0) {
        fprintf(stderr, "EVIOCGRAB failed: %s\n", strerror(errno));
        return 1;
    }

    uinput_fd = setup_uinput(real_fd);
    if (uinput_fd < 0) {
        fprintf(stderr, "uinput setup failed: %s\n", strerror(errno));
        ioctl(real_fd, EVIOCGRAB, 0);
        return 1;
    }

    std::thread net(network_thread, port);
    net.detach();

    struct pollfd fds[1];
    fds[0].fd = real_fd;
    fds[0].events = POLLIN;

    struct input_event ev;
    bool synced = false;

    while (running) {
        int pr = poll(fds, 1, 8); // 8 ms
        if (pr > 0 && (fds[0].revents & POLLIN)) {
            while (read(real_fd, &ev, sizeof(ev)) == sizeof(ev)) {
                // копируем реальное событие в uinput
                write(uinput_fd, &ev, sizeof(ev));
                if (ev.type == EV_SYN && ev.code == SYN_REPORT) {
                    synced = true;
                }
            }
        }

        // добавляем виртуальный палец после SYN_REPORT реального потока
        if (synced) {
            int cmd = aim_cmd.exchange(0);
            if (cmd != 0) {
                emit_virtual_finger(cmd, aim_x.load(), aim_y.load());
            }
            synced = false;
        }
    }

    ioctl(real_fd, EVIOCGRAB, 0);
    close(real_fd);
    close(uinput_fd);
    return 0;
}
