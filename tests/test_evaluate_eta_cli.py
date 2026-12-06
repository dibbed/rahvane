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
