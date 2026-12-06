// Standalone target: link rc_map.c, rc_status_led.cpp, rc_input_mode.cpp and Threads.
// The embedded server entry point is renamed; tests never start its event loop.
#define main rc_output_embedded_server_main
#include "../src/web_server.cpp"
#undef main

static int failures = 0;
static void expect(bool ok, const std::string& message) {
    if (!ok) { std::cerr << "FAIL: " << message << '\n'; ++failures; }
}

int main() {
    Config cfg;
    expect(cfg.rcOutDataBits == 8 && cfg.rcOutParity == "none" && cfg.rcOutStopBits == 1,
           "default serial framing");
    expect(!cfg.uart2UdpEnabled && cfg.uart2UdpBaud == 115200 &&
           cfg.uart2UdpHost == "10.0.0.2" && cfg.uart2UdpPort == 14550, "default UDP settings");

    const std::string patch = R"({"mode":"sbus_custom","baud":"4000000",
        "data_bits":7,"parity":"even","stop_bits":2,"uart2_udp_enabled":true,
        "uart2_udp_baud":9600,"uart2_udp_host":"192.168.1.23","uart2_udp_port":65535})";
    expect(updateRcOutput(patch, cfg, true), "parse all new fields");
    expect(cfg.rcOutMode == "sbus_custom" && cfg.rcOutBaud == "4000000" &&
           cfg.rcOutDataBits == 7 && cfg.rcOutParity == "even" && cfg.rcOutStopBits == 2 &&
           cfg.uart2UdpEnabled && cfg.uart2UdpBaud == 9600 &&
           cfg.uart2UdpHost == "192.168.1.23" && cfg.uart2UdpPort == 65535, "apply all new fields");
    expect(updateRcOutput(R"({"baud":9600,"data_bits":5,"stop_bits":1,"parity":"odd",
        "uart2_udp_baud":4000000,"uart2_udp_port":1})", cfg, true), "lower and upper bounds");
    expect(updateRcOutput(R"({"baud":"auto","data_bits":8,"parity":"none"})", cfg, true), "auto baud and defaults");

    // A valid change accompanies every bad field to detect partial mutation.
    const std::vector<std::string> invalid = {
        R"("data_bits":4)", R"("data_bits":9)", R"("data_bits":"8")", R"("data_bits":7.5)",
        R"("data_bits":null)", R"("parity":"mark")", R"("parity":1)",
        R"("stop_bits":0)", R"("stop_bits":3)", R"("stop_bits":true)",
        R"("uart2_udp_port":0)", R"("uart2_udp_port":65536)", R"("uart2_udp_port":"14550")",
        R"("uart2_udp_host":"localhost")", R"("uart2_udp_host":"256.1.2.3")",
        R"("uart2_udp_host":"::1")", R"("uart2_udp_host":"1.2.3")", R"("uart2_udp_host":123)",
        R"("baud":"9599")", R"("baud":4000001)", R"("baud":"115200oops")",
        R"("baud":115200.0)", R"("baud":true)", R"("baud":"")",
        R"("uart2_udp_baud":9599)", R"("uart2_udp_baud":4000001)",
        R"("uart2_udp_baud":"115200")", R"("uart2_udp_enabled":"false")",
        R"("mode":"invalid")", R"("crsf_period_ms":4)", R"("sbus_std":"true")",
        R"("src_cfg":false)", R"("src_cfg":{"st1_min":"1000"})"
    };
    // Missing flash path makes route-level invalid requests read defaults without I/O side effects.
    const char* originalDevice = CFG_DEV;
    CFG_DEV = "/tmp/rc_output_config_test_nonexistent/flash";
    for (const auto& field : invalid) {
        std::string body = "{\"mode\":\"crsf\",\"lock\":\"1\"," + field + "}";
        const std::string before = apiRcOutput(cfg);
        expect(!updateRcOutput(body, cfg, true), "reject " + field);
        expect(apiRcOutput(cfg) == before, "unchanged after " + field);
        Request req;
        req.method = "POST";
        req.path = "/api/rc/output";
        req.body = body;
        expect(handleRequest(req).code == 400, "HTTP 400 for " + field);
    }
    CFG_DEV = originalDevice;
    for (const auto& bad : {"{", "[]", "{\"data_bits\":8,}", "{\"data_bits\":8}junk",
                            "{\"data_bits\":08}", "{\"data_bits\":8,\"data_bits\":7}"}) {
        const std::string before = apiRcOutput(cfg);
        expect(!updateRcOutput(bad, cfg, true) && apiRcOutput(cfg) == before, "reject malformed JSON atomically");
    }

    Config loaded;
    const std::string defaults = apiRcOutput(loaded);
    for (const auto& field : invalid) {
        Config bad;
        expect(updateRcOutput("{" + field + "}", bad, false), "tolerate corrupt loaded field");
        expect(apiRcOutput(bad) == defaults, "corrupt loaded field keeps default: " + field);
    }
    std::string nested = std::string("{\"rc_output\":{\"src_cfg\":{\"") + rc_cfg_names[0] +
        "\":1000},\"data_bits\":6,\"parity\":\"odd\",\"uart2_udp_port\":1234}}";
    expect(updateRcOutput(jsonObj(nested, "rc_output"), loaded, false), "extract nested rc_output");
    expect(loaded.rcOutDataBits == 6 && loaded.rcOutParity == "odd" && loaded.uart2UdpPort == 1234 &&
           loaded.rcSrcCfg.v[0] == 1000, "load fields after nested src_cfg");

    cfg.rcInputMode = "v3s_adb";
    expect(jsonStr(apiRcOutput(cfg), "device") == "/dev/ttyS1", "GET ADB output UART1");
    cfg.rcInputMode = "v3s_serial";
    expect(jsonStr(apiRcOutput(cfg), "device") == cfg.rcOutDevice, "GET non-ADB configured device");

    // Exercise the real serializer against a temporary regular file, never MTD.
    char path[] = "/tmp/rc_output_config_test_XXXXXX";
    int fd = mkstemp(path);
    expect(fd >= 0, "create temporary flash fixture");
    if (fd >= 0) {
        close(fd);
        CFG_DEV = path;
        expect(saveConfig(cfg), "save config fixture");
        std::ifstream flash(path, std::ios::binary);
        flash.seekg(CFG_OFFSET);
        uint16_t len = 0;
        flash.read(reinterpret_cast<char*>(&len), sizeof(len));
        std::string saved(len, '\0');
        flash.read(&saved[0], len);
        std::string ro = jsonObj(saved, "rc_output");
        Config roundtrip;
        expect(updateRcOutput(ro, roundtrip, false), "load saved rc_output object");
        roundtrip.rcInputMode = cfg.rcInputMode;
        expect(apiRcOutput(roundtrip) == apiRcOutput(cfg), "new fields survive save/load roundtrip");
        for (const char* field : {"data_bits", "parity", "stop_bits", "uart2_udp_enabled",
                                "uart2_udp_baud", "uart2_udp_host", "uart2_udp_port"})
            expect(ro.find(std::string("\"") + field + "\"") < ro.find("\"src_cfg\""), "flat field before src_cfg");
        CFG_DEV = originalDevice;
        unlink(path);
    }
    std::cout << "rc_output_config_test: " << failures << " failures\n";
    return failures ? 1 : 0;
}
