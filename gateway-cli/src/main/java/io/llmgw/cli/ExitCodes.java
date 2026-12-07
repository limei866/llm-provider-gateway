package io.llmgw.cli;

import io.llmgw.spi.ErrorCode;

/** 各子命令共用的退出码；其取值属于 CLI 对外约定的一部分。 */
public final class ExitCodes {

    public static final int OK = 0;
    public static final int USAGE = 2;
    public static final int INVALID_REQUEST = 3;
    public static final int PROVIDER = 4;
    public static final int UPSTREAM = 5;
    public static final int TIMEOUT = 6;
    public static final int CONFIG = 7;

    private ExitCodes() {
    }

    /** 把 {@link GatewayException} 的错误码映射为文档约定的进程退出码。 */
    public static int forError(ErrorCode code) {
        return switch (code) {
            case INVALID_REQUEST -> INVALID_REQUEST;
            case PROVIDER_NOT_FOUND, PROVIDER_DISABLED -> PROVIDER;
            case UPSTREAM_ERROR, INVALID_RESPONSE -> UPSTREAM;
            case TIMEOUT -> TIMEOUT;
            case CONFIG_INVALID, INTERNAL -> CONFIG;
        };
    }
}
