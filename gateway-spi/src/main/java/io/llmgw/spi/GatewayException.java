package io.llmgw.spi;

/**
 * provider 唯一允许抛出的异常类型。其他异常都会被 core 捕获，并统一归类为
 * {@link ErrorCode#INTERNAL}。
 */
public class GatewayException extends Exception {

    private static final long serialVersionUID = 1L;

    private final ErrorCode code;
    private final boolean retriable;
    private final String providerId;

    public GatewayException(ErrorCode code, String message, boolean retriable, String providerId) {
        super(message);
        this.code = code;
        this.retriable = retriable;
        this.providerId = providerId;
    }

    public GatewayException(ErrorCode code, String message, boolean retriable, String providerId,
                            Throwable cause) {
        super(message, cause);
        this.code = code;
        this.retriable = retriable;
        this.providerId = providerId;
    }

    public ErrorCode code() {
        return code;
    }

    public boolean retriable() {
        return retriable;
    }

    public String providerId() {
        return providerId;
    }
}
