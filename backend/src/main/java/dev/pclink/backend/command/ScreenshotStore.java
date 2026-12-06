package dev.pclink.backend.command;

import org.springframework.stereotype.Component;

/** Screenshots in transit from a PC to its owner's phone (PROTOCOL.md: Screenshot image path). */
@Component
public class ScreenshotStore extends HandOffStore {
    public static final int MAX_BYTES = 4 * 1024 * 1024;
}
