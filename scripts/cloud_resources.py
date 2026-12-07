import argparse
import json
import os
from pathlib import Path


def parse_process(status: str, stat: str, ticks: int) -> dict:
    values = {}
    for line in status.splitlines():
        key, _, value = line.partition(":")
        if key in {"VmRSS", "VmHWM"}:
            fields = value.split()
            if len(fields) != 2 or fields[1] != "kB":
                raise ValueError("Unexpected kernel memory unit")
            values[key] = int(fields[0])
        elif key == "Threads":
            values[key] = int(value.strip())
    fields = stat.rsplit(")", 1)[-1].split()
    if not {"VmRSS", "VmHWM", "Threads"} <= values.keys() or len(fields) < 13 or ticks <= 0:
        raise ValueError("Missing process measurements")
    cpu_ticks = int(fields[11]) + int(fields[12])
    if not 0 <= values["VmRSS"] <= values["VmHWM"] or values["Threads"] < 1 or cpu_ticks < 0:
        raise ValueError("Inconsistent process measurements")
    return {
        "rss_kib": values["VmRSS"],
        "peak_rss_kib": values["VmHWM"],
        "cpu_seconds": round(cpu_ticks / ticks, 3),
        "threads": values["Threads"],
    }


def snapshot(pid: int) -> dict:
    if pid <= 0:
        raise ValueError("Invalid process ID")
    root = Path("/proc") / str(pid)
    return parse_process(
        (root / "status").read_text(),
        (root / "stat").read_text(),
        os.sysconf("SC_CLK_TCK"),
    )


def main():
    parser = argparse.ArgumentParser(description="Measure local Linux process resources")
    parser.add_argument("--engine", type=int, required=True)
    parser.add_argument("--api", type=int, required=True)
    args = parser.parse_args()
    print(json.dumps({"valhalla": snapshot(args.engine), "api": snapshot(args.api)}, indent=2))


if __name__ == "__main__":
    main()
