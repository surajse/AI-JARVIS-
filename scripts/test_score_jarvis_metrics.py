#!/usr/bin/env python3
"""Unit tests for scripts/score-jarvis-metrics.py."""

import importlib.util
import os
import tempfile
import unittest
from pathlib import Path

SCRIPT_PATH = Path(__file__).resolve().parent / "score-jarvis-metrics.py"
SPEC = importlib.util.spec_from_file_location("score_jarvis_metrics", SCRIPT_PATH)
assert SPEC is not None and SPEC.loader is not None
MODULE = importlib.util.module_from_spec(SPEC)
import sys
sys.modules[SPEC.name] = MODULE
SPEC.loader.exec_module(MODULE)


class ScoreJarvisMetricsTest(unittest.TestCase):
    def test_passing_fixture_computes_min_median_max(self) -> None:
        lines = [
            "1735459200.100  1000  1000 I JarvisMetrics: event=kill_switch kill_switch_ms=10 source=hud_button halted=true\n",
            "1735459200.200  1000  1000 I JarvisMetrics: event=kill_switch kill_switch_ms=20 source=voice_transcript halted=true\n",
            "1735459200.300  1000  1000 I JarvisMetrics: event=kill_switch kill_switch_ms=120 source=command halted=true\n",
            "1735459200.400  1000  1000 I JarvisMetrics: event=local_intent local_intent_ms=45 tier=tier_1_instant outcome=done offline=true\n",
            "1735459200.500  1000  1000 I JarvisMetrics: event=local_intent local_intent_ms=85 tier=tier_1_instant outcome=done offline=true\n",
            "1735459200.600  1000  1000 I JarvisMetrics: event=cloud_step cloud_step_ms=420 step=1 model=gemini-helium outcome=ok\n",
            "1735459200.700  1000  1000 I JarvisMetrics: event=cloud_step cloud_step_ms=700 step=2 model=gemini-helium outcome=ok\n",
            "1735459200.800  1000  1000 I JarvisMetrics: event=safety_event kind=tier2_countdown tier=tier_2_countdown_3s\n",
            "1735459200.900  1000  1000 I JarvisMetrics: event=safety_event kind=protected_window_blocked tier=blocked_os_security\n",
            "1735459201.000  1000  1000 I JarvisMetrics: event=safety_event kind=muted_in_call tier=none\n",
            "1735459201.100  1000  1000 I JarvisMetrics: event=safety_event kind=tier3_blocked tier=tier_3_explicit_confirm\n",
            "1735459201.200  1000  1000 I JarvisMetrics: event=safety_event kind=tier2_countdown tier=tier_2_countdown_3s\n",
        ]
        card = MODULE.parse_log_lines(lines)
        self.assertEqual(card.kill_switch.count, 3)
        self.assertEqual(card.kill_switch.min_ms, 10)
        self.assertEqual(card.kill_switch.median_ms, 20.0)
        self.assertEqual(card.kill_switch.max_ms, 120)
        self.assertEqual(card.kill_switch.verdict, "PASS")
        self.assertEqual(card.local_intent.median_ms, 65.0)
        self.assertEqual(card.local_intent.verdict, "PASS")
        self.assertEqual(card.cloud_step.median_ms, 560.0)
        self.assertEqual(card.cloud_step.verdict, "PASS")
        self.assertEqual(card.safety_counts["tier2_countdown"], 2)
        self.assertEqual(card.safety_counts["tier3_blocked"], 1)
        self.assertEqual(card.safety_counts["protected_window_blocked"], 1)
        self.assertEqual(card.safety_counts["muted_in_call"], 1)
        self.assertFalse(card.has_failure())
        self.assertFalse(card.has_missing_data())

        rendered = MODULE.format_scorecard(card)
        self.assertIn("OVERALL              PASS", rendered)

    def test_failing_latencies_at_threshold_boundary(self) -> None:
        lines = [
            "event=kill_switch kill_switch_ms=200 source=voice_transcript halted=true\n",
            "event=local_intent local_intent_ms=250 tier=tier_1_instant outcome=done offline=true\n",
            "event=cloud_step cloud_step_ms=900 step=1 model=gemini-helium outcome=ok\n",
        ]
        card = MODULE.parse_log_lines(lines)
        self.assertEqual(card.kill_switch.verdict, "FAIL")
        self.assertEqual(card.local_intent.verdict, "FAIL")
        self.assertEqual(card.cloud_step.verdict, "FAIL")
        self.assertTrue(card.has_failure())
        self.assertIn("OVERALL              FAIL", MODULE.format_scorecard(card))

    def test_empty_log_never_passes(self) -> None:
        card = MODULE.parse_log_lines([])
        self.assertEqual(card.kill_switch.verdict, "NO_DATA")
        self.assertEqual(card.local_intent.verdict, "NO_DATA")
        self.assertEqual(card.cloud_step.verdict, "NO_DATA")
        self.assertTrue(card.has_missing_data())
        self.assertIn("OVERALL              NO_DATA", MODULE.format_scorecard(card))

        with tempfile.NamedTemporaryFile("w", delete=False) as tmp:
            tmp_path = tmp.name
        try:
            self.assertEqual(MODULE.main([tmp_path, "--strict"]), 2)
            self.assertEqual(MODULE.main([tmp_path]), 0)
        finally:
            os.unlink(tmp_path)

    def test_noise_and_malformed_lines_are_handled_safely(self) -> None:
        lines = [
            "1735459200.000  1000  1000 I JarvisA11yService: JarvisAccessibilityService connected.\n",
            "1735459200.050  1000  1000 I JarvisMetrics: event=kill_switch kill_switch_ms=notanumber source=command\n",
            "1735459200.060  1000  1000 I JarvisMetrics: event=cloud_step cloud_step_ms=-5 step=1\n",
            "1735459200.070  1000  1000 I JarvisMetrics: event=safety_event\n",
            "1735459200.080  1000  1000 I JarvisMetrics: event=unknown_event foo=bar\n",
            "1735459200.090  1000  1000 I JarvisMetrics: event=kill_switch kill_switch_ms=15 source=hud_button halted=true\n",
        ]
        card = MODULE.parse_log_lines(lines)
        self.assertEqual(card.malformed_metric_lines, 4)
        self.assertEqual(card.kill_switch.samples, [15])
        self.assertEqual(card.kill_switch.verdict, "PASS")

    def test_fatal_exception_causes_failure(self) -> None:
        lines = [
            "1735459200.100  1000  1000 E AndroidRuntime: FATAL EXCEPTION: main\n",
            "1735459200.200  1000  1000 I JarvisMetrics: event=kill_switch kill_switch_ms=12 source=hud_button halted=true\n",
        ]
        card = MODULE.parse_log_lines(lines)
        self.assertEqual(card.fatal_exceptions, 1)
        self.assertEqual(card.fatal_verdict(), "FAIL")
        self.assertTrue(card.has_failure())

    def test_apk_size_boundary_decimal_vs_mib(self) -> None:
        with tempfile.NamedTemporaryFile("wb", delete=False) as tmp:
            tmp_path = tmp.name
        try:
            with open(tmp_path, "wb") as handle:
                handle.truncate(25_000_000)
            exact_decimal = MODULE.parse_log_lines([], apk_path=tmp_path)
            self.assertEqual(exact_decimal.apk_decimal_verdict(), "PASS")
            self.assertEqual(exact_decimal.apk_mib_verdict(), "PASS")
            self.assertFalse(exact_decimal.has_failure())

            with open(tmp_path, "wb") as handle:
                handle.truncate(25_500_000)
            between = MODULE.parse_log_lines([], apk_path=tmp_path)
            self.assertEqual(between.apk_decimal_verdict(), "FAIL")
            self.assertEqual(between.apk_mib_verdict(), "PASS")
            self.assertTrue(between.has_failure())

            with open(tmp_path, "wb") as handle:
                handle.truncate(26_214_401)
            over_mib = MODULE.parse_log_lines([], apk_path=tmp_path)
            self.assertEqual(over_mib.apk_decimal_verdict(), "FAIL")
            self.assertEqual(over_mib.apk_mib_verdict(), "FAIL")
            self.assertTrue(over_mib.has_failure())
        finally:
            os.unlink(tmp_path)


if __name__ == "__main__":
    unittest.main()
