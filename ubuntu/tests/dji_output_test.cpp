#define main dji_daemon_main
#include "../src/dji_rc.cpp"
#undef main
#include <cassert>
#include <poll.h>

int main() {
    int master = posix_openpt(O_RDWR | O_NOCTTY | O_NONBLOCK);
    assert(master >= 0 && grantpt(master) == 0 && unlockpt(master) == 0);
    const char *slave = ptsname(master);
    assert(same_uart(slave, slave));
    rc_map_set_cfg(nullptr);
    rc_state_t state{};
    state.type = RC_APP_FUSED;
    state.ch[0] = 660; state.ch[1] = -660;
    for (char mode : {'u', 's'}) {
        g_out_mode = mode;
        int fd = uart_open_out(slave, 115200, false);
        assert(fd >= 0);
        termios2 settings{};
        assert(ioctl(fd, TCGETS2, &settings) == 0);
        assert(settings.c_ospeed == 115200 && (settings.c_cflag & CSIZE) == CS8);
        assert(!(settings.c_cflag & (PARENB | CSTOPB)));
        g_out_fd = fd;
        uint16_t channels[16];
        build_output_channels(state, channels, false);
        uint8_t expected[27], actual[27];
        int len = mode == 'u' ? 27 : 25;
        if (mode == 'u') sbus_custom_encode(channels, expected);
        else sbus_encode(channels, expected);
        out_send(state);
        pollfd p{master, POLLIN, 0};
        assert(poll(&p, 1, 500) == 1);
        assert(read(master, actual, sizeof(actual)) == len);
        assert(memcmp(actual, expected, len) == 0);
        g_out_fd = -1;
        close(fd);
    }
    close(master);
    return 0;
}
