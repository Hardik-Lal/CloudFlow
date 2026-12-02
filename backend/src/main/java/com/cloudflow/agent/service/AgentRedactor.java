package com.cloudflow.agent.service;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Removes values that look like credentials before agent text is stored or shown. Environment
 * secrets are masked separately by value (see EnvironmentSecretMasker); this catches secrets a user
 * pastes into a message and common token formats in logs.
 */
public final class AgentRedactor {

  static final String MASK = "[redacted]";

  private static final List<Pattern> PATTERNS =
      List.of(
          // GitHub, OpenAI and AWS style tokens.
          Pattern.compile("\\b(gh[pousr]_[A-Za-z0-9]{20,})\\b"),
          Pattern.compile("\\b(github_pat_[A-Za-z0-9_]{20,})\\b"),
          Pattern.compile("\\b(sk-[A-Za-z0-9_-]{16,})\\b"),
          Pattern.compile("\\b(AKIA[0-9A-Z]{16})\\b"),
          // JWTs.
          Pattern.compile("\\b(eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,})"),
          // password=..., token: ..., api_key=...
          Pattern.compile(
              "(?i)\\b(?:password|passwd|secret|token|api[_-]?key)\\s*[:=]\\s*['\"]?([^\\s'\",;]{4,})"),
          // Credentials in URLs: scheme://user:password@host
          Pattern.compile("://[^\\s/:@]+:([^\\s/@]+)@"));

  private AgentRedactor() {}

  public static String redact(String text) {
    if (text == null || text.isEmpty()) {
      return text;
    }
    String result = text;
    for (Pattern pattern : PATTERNS) {
      var matcher = pattern.matcher(result);
      StringBuilder out = new StringBuilder();
      while (matcher.find()) {
        String whole = matcher.group();
        String secret = matcher.group(1);
        matcher.appendReplacement(
            out, java.util.regex.Matcher.quoteReplacement(whole.replace(secret, MASK)));
      }
      matcher.appendTail(out);
      result = out.toString();
    }
    return result;
  }
}
