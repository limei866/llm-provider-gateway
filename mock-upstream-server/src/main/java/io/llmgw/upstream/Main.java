package io.llmgw.upstream;

import java.io.IOException;
import java.util.Locale;

/** 本地模拟服务进程入口；--port 0 输出实际端口，便于自动验收避免端口冲突。 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) throws IOException {
        int port = 8099;
        long delay = 5000;
        MockUpstreamServer.Mode mode = MockUpstreamServer.Mode.NORMAL;
        for (int index = 0; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("each option requires a value");
            }
            switch (args[index]) {
                case "--port":
                    port = Integer.parseInt(args[index + 1]);
                    break;
                case "--mode":
                    mode = MockUpstreamServer.Mode.valueOf(args[index + 1].toUpperCase(Locale.ROOT));
                    break;
                case "--delay-ms":
                    delay = Long.parseLong(args[index + 1]);
                    break;
                default:
                    throw new IllegalArgumentException("unknown option: " + args[index]);
            }
        }
        MockUpstreamServer server = new MockUpstreamServer(port, mode, delay);
        Runtime.getRuntime().addShutdownHook(new Thread(server::close));
        server.start();
        System.out.println("PORT=" + server.port());
    }
}
