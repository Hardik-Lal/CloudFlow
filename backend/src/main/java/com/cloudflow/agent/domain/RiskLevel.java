package com.cloudflow.agent.domain;

/** How much harm an action could do: reads are LOW, changes MEDIUM, production changes HIGH. */
public enum RiskLevel {
  LOW,
  MEDIUM,
  HIGH
}
