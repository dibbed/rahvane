import pytest

from scripts.cloud_resources import parse_process


def test_process_peak_memory_and_cpu_without_process_identifiers():
    status = "Name:\tfixture\nVmRSS:\t1234 kB\nVmHWM:\t2048 kB\nThreads:\t3\n"
    fields = ["S", "1", "2", "3", "0", "0", "0", "0", "0", "0", "0", "75", "25"]
    stat = "12 (a process ) name) " + " ".join(fields)
    result = parse_process(status, stat, ticks=100)
    assert result == {"rss_kib": 1234, "peak_rss_kib": 2048, "cpu_seconds": 1.0, "threads": 3}


def test_missing_or_inconsistent_kernel_metrics_fail_instead_of_guessing():
    with pytest.raises(ValueError):
        parse_process("VmRSS: 4 kB\n", "1 (test) S", 100)
    with pytest.raises(ValueError):
        parse_process("VmRSS: 4 kB\nVmHWM: 3 kB\nThreads: 1\n",
                      "1 (test) S 1 2 3 0 0 0 0 0 0 0 1 1", 100)
