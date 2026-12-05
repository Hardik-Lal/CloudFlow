package com.cloudflow.agent.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AgentRedactorTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "token ghp_abcdefghijklmnopqrstuvwxyz123456 here",
        "key sk-proj-abcdefghijklmnop1234",
        "aws AKIAABCDEFGHIJKLMNOP",
        "password=hunter2!",
        "API_KEY: 'abcd1234'",
        "postgres://app:s3cr3tpass@db:5432/app",
        "jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N"
      })
  void masksCredentialLookingValues(String text) {
    String redacted = AgentRedactor.redact(text);
    assertThat(redacted).contains(AgentRedactor.MASK);
    assertThat(redacted)
        .doesNotContain("ghp_abcdefghijklmnopqrstuvwxyz123456")
        .doesNotContain("hunter2")
        .doesNotContain("s3cr3tpass")
        .doesNotContain("AKIAABCDEFGHIJKLMNOP")
        .doesNotContain("abcd1234");
  }

  @Test
  void leavesOrdinaryTextAlone() {
    String text = "Deploy commit abc1234 to staging; the password field is empty";
    assertThat(AgentRedactor.redact(text)).isEqualTo(text);
  }
}
