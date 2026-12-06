package dev.pclink.backend.command;

import org.springframework.stereotype.Component;

/** Clipboard text in transit from a PC to its owner's phone (PROTOCOL.md: Clipboard, 0.9.4). UTF-8 bytes. */
@Component
public class ClipboardStore extends HandOffStore {
    public static final int MAX_BYTES = 1024 * 1024;
}
