package com.cloudflow.cost.service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Measured usage of one environment over a window, from the monitoring metrics in Prometheus. CPU
 * is in percent of one core; memory in bytes (working set).
 *
 * @param observedHours hours actually covered by samples (gaps are not counted)
 */
public record Usage(
    Instant windowStart,
    Instant windowEnd,
    double observedHours,
    long samples,
    Double cpuAvgPercent,
    Double cpuP95Percent,
    Double cpuMaxPercent,
    Double memoryAvgBytes,
    Double memoryP95Bytes,
    Double memoryMaxBytes,
    String missingReason) {

  public static Usage missing(Instant start, Instant end, String reason) {
    return new Usage(start, end, 0, 0, null, null, null, null, null, null, reason);
  }

  public boolean available() {
    return missingReason == null && samples > 0;
  }

  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("windowStart", windowStart.toString());
    map.put("windowEnd", windowEnd.toString());
    map.put("observedHours", round(observedHours));
    map.put("samples", samples);
    map.put("cpuAvgPercentOfCore", round(cpuAvgPercent));
    map.put("cpuP95PercentOfCore", round(cpuP95Percent));
    map.put("cpuMaxPercentOfCore", round(cpuMaxPercent));
    map.put("memoryAvgMb", mb(memoryAvgBytes));
    map.put("memoryP95Mb", mb(memoryP95Bytes));
    map.put("memoryMaxMb", mb(memoryMaxBytes));
    if (missingReason != null) {
      map.put("missingReason", missingReason);
    }
    return map;
  }

  static Double round(Double value) {
    return value == null ? null : Math.round(value * 100) / 100.0;
  }

  static Double mb(Double bytes) {
    return bytes == null ? null : round(bytes / 1024 / 1024);
  }
}
