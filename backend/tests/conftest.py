"""Isolate in-memory API rate-limit counters between test cases."""
import pytest

from friday import main


@pytest.fixture(autouse=True)
def reset_process_local_rate_limits():
    main._request_times.clear()
    yield
    main._request_times.clear()
