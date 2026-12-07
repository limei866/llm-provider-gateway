package io.llmgw.spi;

/** 一条聊天消息。role 只能是网关支持的三种取值之一。 */
public record Message(Role role, String content) {

    public enum Role { SYSTEM, USER, ASSISTANT }
}
