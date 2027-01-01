"""One local MLX benchmark process per macOS user, shared across worktrees."""
import fcntl
from pathlib import Path


def acquire():
    # Per-user path is independent of Gradle's per-task TMPDIR.
    directory = Path.home() / "Library" / "Caches" / "VivyBench"
    directory.mkdir(parents=True, exist_ok=True)
    stream = (directory / "mlx.lock").open("a")
    try:
        fcntl.flock(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        stream.close()
        raise SystemExit("Local MLX benchmark busy. Finish the active run before loading weights.") from None
    return stream
