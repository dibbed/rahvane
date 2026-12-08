import json
import sys

import pytest

from scripts import evaluate_eta


def test_cli_outputs_aggregates_without_identifiers(tmp_path, monkeypatch, capsys):
    path = tmp_path / "synthetic.json"
    path.write_text(json.dumps([{
        "trip_id": "opaque-fixture",
        "provider": "valhalla",
        "predicted_at": "2026-01-11T00:00:00Z",
        "completed_at": "2026-01-11T00:02:00Z",
        "predicted_s": 100,
        "actual_s": 120,
    }]), encoding="utf-8")
    monkeypatch.setattr(sys, "argv", [
        "evaluate_eta", "--input", str(path), "--cutoff", "2026-01-10T00:00:00Z"
    ])
    evaluate_eta.main()
    output = capsys.readouterr().out
    assert "opaque-fixture" not in output
    result = json.loads(output)["providers"][0]
    assert result["baseline"]["mae_s"] == 20
    assert result["corrected"] is None


def test_cli_does_not_echo_invalid_data(tmp_path, monkeypatch, capsys):
    path = tmp_path / "invalid.json"
    path.write_text('[{"unexpected":"private-fixture"}]', encoding="utf-8")
    monkeypatch.setattr(sys, "argv", [
        "evaluate_eta", "--input", str(path), "--cutoff", "2026-01-10T00:00:00Z"
    ])
    with pytest.raises(SystemExit) as exc:
        evaluate_eta.main()
    assert exc.value.code == 2
    assert "private-fixture" not in capsys.readouterr().err


def test_cli_provider_comparison_remains_aggregate(tmp_path, monkeypatch, capsys):
    path = tmp_path / "synthetic-pair.json"
    row = {
        "trip_id": "opaque-paired-fixture",
        "provider": "valhalla",
        "predicted_at": "2026-01-11T00:00:00Z",
        "completed_at": "2026-01-11T00:02:00Z",
        "predicted_s": 100,
        "actual_s": 120,
    }
    path.write_text(json.dumps([
        row, {**row, "provider": "other", "predicted_s": 115}
    ]), encoding="utf-8")
    monkeypatch.setattr(sys, "argv", [
        "evaluate_eta", "--input", str(path), "--cutoff", "2026-01-10T00:00:00Z",
        "--compare-providers", "valhalla", "other",
    ])
    evaluate_eta.main()
    output = capsys.readouterr().out
    assert "opaque-paired-fixture" not in output
    result = json.loads(output)["provider_comparison"]
    assert result["matched_count"] == 1
    assert result["mae_gain_s"] == 15
    assert result["average_eta_baseline"]["mae_s"] == 12.5
    assert result["lowest_eta_baseline"]["mae_s"] == 20
    assert result["paired_gain"] is None


def test_cli_recent_window_is_explicit_and_aggregate(tmp_path, monkeypatch, capsys):
    row = {
        "trip_id": "opaque-training-fixture",
        "provider": "valhalla",
        "predicted_at": "2026-01-09T00:00:00Z",
        "completed_at": "2026-01-09T00:02:00Z",
        "predicted_s": 100,
        "actual_s": 120,
    }
    path = tmp_path / "synthetic-recent.json"
    path.write_text(json.dumps([
        row, {**row, "trip_id": "opaque-holdout-fixture",
              "predicted_at": "2026-01-11T00:00:00Z",
              "completed_at": "2026-01-11T00:02:00Z"}
    ]), encoding="utf-8")
    monkeypatch.setattr(sys, "argv", [
        "evaluate_eta", "--input", str(path), "--cutoff", "2026-01-10T00:00:00Z",
        "--min-train", "1", "--recent-days", "7",
    ])
    evaluate_eta.main()
    output = capsys.readouterr().out
    assert "opaque-" not in output
    recent = json.loads(output)["providers"][0]["recent"]
    assert recent["window_days"] == 7
    assert recent["training_count"] == 1
    assert recent["corrected"]["mae_s"] == 0
    assert recent["mae_gain_vs_global_s"] == 0
