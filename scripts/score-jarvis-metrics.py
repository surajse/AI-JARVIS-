#!/usr/bin/env python3
"""Parse JarvisMetrics logcat output into a guarded-metrics PASS/FAIL scorecard."""

from __future__ import annotations

import argparse
import os
import re
import statistics
import sys
from dataclasses import dataclass, field
from typing import Dict, List, Optional, Tuple

KILL_SWITCH_THRESHOLD_MS = 200.0
LOCAL_INTENT_THRESHOLD_MS = 250.0
CLOUD_STEP_THRESHOLD_MS = 900.0
APK_GUARDRAIL_MB_BYTES = 25_000_000
APK_GUARDRAIL_MIB_BYTES = 26_214_400

KNOWN_SAFETY_KINDS = (
    "tier2_countdown",
    "tier3_blocked",
    "protected_window_blocked",
    "muted_in_call",
)

KV_PATTERN = re.compile(r"\b([a-z][a-z0-9_]*)=(['\"]?)([^\s'\"]+)\2")
METRICS_MARKER = "JarvisMetrics:"
FATAL_MARKER = "FATAL EXCEPTION"


@dataclass
class MetricSummary:
    name: str
    threshold_ms: float
    samples: List[int] = field(default_factory=list)

    @property
    def count(self) -> int:
        return len(self.samples)

    @property
    def min_ms(self) -> Optional[int]:
        return min(self.samples) if self.samples else None

    @property
    def max_ms(self) -> Optional[int]:
        return max(self.samples) if self.samples else None

    @property
    def median_ms(self) -> Optional[float]:
        return float(statistics.median(self.samples)) if self.samples else None

    @property
    def verdict(self) -> str:
        med = self.median_ms
        if med is None:
            return "NO_DATA"
        return "PASS" if med < self.threshold_ms else "FAIL"


@dataclass
class Scorecard:
    kill_switch: MetricSummary = field(
        default_factory=lambda: MetricSummary("kill_switch_ms", KILL_SWITCH_THRESHOLD_MS)
    )
    local_intent: MetricSummary = field(
        default_factory=lambda: MetricSummary("local_intent_ms", LOCAL_INTENT_THRESHOLD_MS)
    )
    cloud_step: MetricSummary = field(
        default_factory=lambda: MetricSummary("cloud_step_ms", CLOUD_STEP_THRESHOLD_MS)
    )
    safety_counts: Dict[str, int] = field(
        default_factory=lambda: {kind: 0 for kind in KNOWN_SAFETY_KINDS}
    )
    fatal_exceptions: int = 0
    malformed_metric_lines: int = 0
    apk_bytes: Optional[int] = None
    apk_path: Optional[str] = None

    def apk_decimal_verdict(self) -> str:
        if self.apk_bytes is None:
            return "NO_DATA"
        return "PASS" if self.apk_bytes <= APK_GUARDRAIL_MB_BYTES else "FAIL"

    def apk_mib_verdict(self) -> str:
        if self.apk_bytes is None:
            return "NO_DATA"
        return "PASS" if self.apk_bytes <= APK_GUARDRAIL_MIB_BYTES else "FAIL"

    def fatal_verdict(self) -> str:
        return "PASS" if self.fatal_exceptions == 0 else "FAIL"

    def has_failure(self) -> bool:
        metrics = (self.kill_switch, self.local_intent, self.cloud_step)
        if any(m.verdict == "FAIL" for m in metrics):
            return True
        if self.fatal_exceptions > 0:
            return True
        if self.apk_decimal_verdict() == "FAIL":
            return True
        return False

    def has_missing_data(self) -> bool:
        metrics = (self.kill_switch, self.local_intent, self.cloud_step)
        return any(m.verdict == "NO_DATA" for m in metrics)


def _parse_non_negative_int(raw: str) -> Optional[int]:
    if not raw.isdigit():
        return None
    return int(raw)


def _extract_payload(line: str) -> Optional[str]:
    if METRICS_MARKER in line:
        return line.split(METRICS_MARKER, 1)[1].strip()
    stripped = line.strip()
    if stripped.startswith("event="):
        return stripped
    return None


def parse_log_lines(lines: List[str], apk_path: Optional[str] = None) -> Scorecard:
    scorecard = Scorecard(apk_path=apk_path)
    if apk_path is not None:
        scorecard.apk_bytes = os.path.getsize(apk_path)

    for raw_line in lines:
        if FATAL_MARKER in raw_line:
            scorecard.fatal_exceptions += 1

        payload = _extract_payload(raw_line)
        if not payload:
            continue

        fields = {m.group(1): m.group(3) for m in KV_PATTERN.finditer(payload)}
        event = fields.get("event")
        if event == "kill_switch":
            val = _parse_non_negative_int(fields.get("kill_switch_ms", ""))
            if val is None:
                scorecard.malformed_metric_lines += 1
            else:
                scorecard.kill_switch.samples.append(val)
        elif event == "local_intent":
            val = _parse_non_negative_int(fields.get("local_intent_ms", ""))
            if val is None:
                scorecard.malformed_metric_lines += 1
            else:
                scorecard.local_intent.samples.append(val)
        elif event == "cloud_step":
            val = _parse_non_negative_int(fields.get("cloud_step_ms", ""))
            if val is None:
                scorecard.malformed_metric_lines += 1
            else:
                scorecard.cloud_step.samples.append(val)
        elif event == "safety_event":
            kind = fields.get("kind", "")
            if not kind:
                scorecard.malformed_metric_lines += 1
            else:
                scorecard.safety_counts[kind] = scorecard.safety_counts.get(kind, 0) + 1
        else:
            scorecard.malformed_metric_lines += 1

    return scorecard


def _fmt_num(value: Optional[float]) -> str:
    if value is None:
        return "-"
    if float(value).is_integer():
        return str(int(value))
    return f"{value:.1f}"


def format_scorecard(scorecard: Scorecard) -> str:
    rows: List[Tuple[str, str, str, str, str, str, str]] = []
    for metric in (scorecard.kill_switch, scorecard.local_intent, scorecard.cloud_step):
        rows.append(
            (
                metric.name,
                f"<{int(metric.threshold_ms)}ms",
                str(metric.count),
                _fmt_num(metric.min_ms),
                _fmt_num(metric.median_ms),
                _fmt_num(metric.max_ms),
                metric.verdict,
            )
        )

    lines = [
        "=== AI Jarvis Harness Guarded-Metrics Scorecard ===",
        f"{'Metric':<20} {'Target':<8} {'N':>4} {'Min':>7} {'Median':>8} {'Max':>7} {'Verdict':>9}",
        "-" * 69,
    ]
    for name, target, count, mn, med, mx, verdict in rows:
        lines.append(f"{name:<20} {target:<8} {count:>4} {mn:>7} {med:>8} {mx:>7} {verdict:>9}")

    lines.append("-" * 69)
    lines.append(
        f"fatal_exceptions     count={scorecard.fatal_exceptions:<4} verdict={scorecard.fatal_verdict()}"
    )
    if scorecard.apk_bytes is not None:
        mb = scorecard.apk_bytes / 1_000_000
        mib = scorecard.apk_bytes / 1_048_576
        lines.append(
            f"apk_size_decimal     {scorecard.apk_bytes:,} bytes ({mb:.2f} MB / 25.00 MB)  verdict={scorecard.apk_decimal_verdict()}"
        )
        lines.append(
            f"apk_size_mib         {scorecard.apk_bytes:,} bytes ({mib:.2f} MiB / 25.00 MiB) verdict={scorecard.apk_mib_verdict()}"
        )
    else:
        lines.append("apk_size             not supplied                              verdict=NO_DATA")

    safety_parts = [f"{k}={v}" for k, v in scorecard.safety_counts.items()]
    lines.append("safety_events        " + " ".join(safety_parts))
    if scorecard.malformed_metric_lines > 0:
        lines.append(f"malformed_lines      {scorecard.malformed_metric_lines}")

    overall = "FAIL" if scorecard.has_failure() else ("NO_DATA" if scorecard.has_missing_data() else "PASS")
    lines.append(f"OVERALL              {overall}")
    return "\n".join(lines)


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Score JarvisMetrics logcat output against guarded latency, safety, and APK-size thresholds."
    )
    parser.add_argument("logcat_file", help="Path to logcat text file captured with adb logcat -v epoch.")
    parser.add_argument("--apk", dest="apk_path", default=None, help="Optional APK path to check against 25 MB / 25 MiB guardrails.")
    parser.add_argument("--strict", action="store_true", help="Exit 2 when any latency metric has NO_DATA.")
    args = parser.parse_args(argv)

    if not os.path.isfile(args.logcat_file):
        print(f"ERROR: Logcat file not found: {args.logcat_file}", file=sys.stderr)
        return 1
    if args.apk_path is not None and not os.path.isfile(args.apk_path):
        print(f"ERROR: APK file not found: {args.apk_path}", file=sys.stderr)
        return 1

    with open(args.logcat_file, "r", encoding="utf-8", errors="replace") as handle:
        log_lines = handle.readlines()

    scorecard = parse_log_lines(log_lines, apk_path=args.apk_path)
    print(format_scorecard(scorecard))

    if scorecard.has_failure():
        return 1
    if args.strict and scorecard.has_missing_data():
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
