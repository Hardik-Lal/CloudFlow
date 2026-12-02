package com.cloudflow.preview.service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

/** The last lines of a preview build, kept with the preview for troubleshooting. */
final class PreviewLog {

  private static final int MAX_LINES = 120;
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC);

  private final Deque<String> lines = new ArrayDeque<>();

  synchronized void add(String line) {
    if (line == null || line.isBlank()) {
      return;
    }
    lines.addLast(TIME.format(Instant.now()) + "  " + line.strip());
    while (lines.size() > MAX_LINES) {
      lines.removeFirst();
    }
  }

  Consumer<String> sink() {
    return this::add;
  }

  synchronized String text() {
    return String.join("\n", lines);
  }
}
