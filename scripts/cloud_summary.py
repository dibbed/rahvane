import json
from pathlib import Path
from xml.etree import ElementTree


def summary(root: Path) -> str:
    lines = [
        "## Gorgan integration (pinned public OSM fixture)",
        "",
        "These are automated engineering tests, not measured driving times or comparative accuracy.",
        "",
    ]
    for name in ("graph.json", "segments.json", "map-matching.txt"):
        lines.append(f"- {name}: {'generated' if (root / name).stat().st_size else 'empty'}"
                     if (root / name).is_file() else f"- {name}: not completed")
    lines += ["", "| Check | Requests | Successful | P50 ms | P95 ms | P99 ms | RPS |",
              "| --- | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for workers in (1, 4, 8):
        path = root / f"asgi-load-{workers}.json"
        if path.is_file() and path.stat().st_size:
            append_batch(lines, f"ASGI x{workers}", json.loads(path.read_text(encoding="utf-8")))
    path = root / "http-load.json"
    if path.is_file() and path.stat().st_size:
        for batch in json.loads(path.read_text(encoding="utf-8"))["batches"]:
            append_batch(lines, f"HTTP x{batch['concurrency']}", batch)
    lines.append("")
    for name in ("python", "web"):
        path = root / f"{name}.xml"
        if path.is_file() and path.stat().st_size:
            doc = ElementTree.parse(path).getroot()
            cases = list(doc.iter("testcase"))
            failed = sum(case.find("failure") is not None or case.find("error") is not None for case in cases)
            skipped = sum(case.find("skipped") is not None for case in cases)
            lines.append(f"- {name}: {len(cases)} tests, {failed} failed/errors, {skipped} skipped")
        else:
            lines.append(f"- {name}: report not produced")
    before, after = root / "resources-before.json", root / "resources-after.json"
    if all(path.is_file() and path.stat().st_size for path in (before, after)):
        initial = json.loads(before.read_text(encoding="utf-8"))
        final = json.loads(after.read_text(encoding="utf-8"))
        lines += ["", "| Process | Peak RSS (MiB) | CPU seconds during HTTP/browser stage |",
                  "| --- | ---: | ---: |"]
        for process in ("valhalla", "api"):
            peak = final[process]["peak_rss_kib"] / 1024
            cpu = final[process]["cpu_seconds"] - initial[process]["cpu_seconds"]
            if cpu < 0:
                raise ValueError("Process CPU counter went backwards")
            lines.append(f"| {process} | {peak:.2f} | {cpu:.3f} |")
    lines += ["", "No live traffic, commercial providers or real-trip accuracy claims.", ""]
    return "\n".join(lines)


def append_batch(lines: list[str], name: str, report: dict):
    latency = report["latency"]
    lines.append(
        f"| {name} | {report['requests']} | {report['successful']} | "
        f"{latency['p50_ms']} | {latency['p95_ms']} | {latency['p99_ms']} | "
        f"{report['requests_per_second']} |"
    )


if __name__ == "__main__":
    print(summary(Path("data/cloud-ci/reports")))
