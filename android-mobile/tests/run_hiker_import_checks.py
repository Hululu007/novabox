"""Pure-JVM checks for Hiker (海阔视界) source detection & conversion (shared HikerSources)."""

from pathlib import Path
import os
import subprocess
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
from android_compile_support import SUFFIX, compile_real_android_sources, resolve_jdk_bin


ROOT = Path(__file__).resolve().parents[2]
JDK = resolve_jdk_bin()


def main() -> int:
    with tempfile.TemporaryDirectory(prefix="hiker-import-checks-") as tmp:
        work_dir = Path(tmp)
        classes_dir = work_dir / "classes"
        runtime_cp = compile_real_android_sources(
            classes_dir=classes_dir,
            work_dir=work_dir,
            test_sources=[ROOT / "android-mobile/tests/HikerImportChecks.java"],
        )
        proc = subprocess.run(
            [
                str(JDK / ("java" + SUFFIX)),
                "-Dfile.encoding=UTF-8",
                "-cp",
                os.pathsep.join([str(classes_dir), *(str(p) for p in runtime_cp)]),
                "HikerImportChecks",
            ],
            cwd=str(ROOT),
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        return proc.returncode


if __name__ == "__main__":
    raise SystemExit(main())
