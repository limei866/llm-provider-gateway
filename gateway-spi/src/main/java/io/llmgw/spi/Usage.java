package io.llmgw.spi;

/** Token 用量统计。未知数值一律记为 0，绝不臆造。 */
public record Usage(int promptTokens, int completionTokens) {

    public static final Usage UNKNOWN = new Usage(0, 0);
}
