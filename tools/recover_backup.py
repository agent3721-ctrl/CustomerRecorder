#!/usr/bin/env python3
"""Create an importable backup from an installed debug APK without changing phone data.

Requires Python 3, Android platform-tools (adb), USB debugging, and an authorized phone.
Run with the app closed: python tools/recover_backup.py CustomerRecorder-rescue.zip
The raw TAR beside the ZIP is an additional safety copy; both contain private data.
"""

import argparse
import json
import shutil
import sqlite3
import subprocess
import tarfile
import tempfile
import zipfile
from pathlib import Path


PACKAGE = "com.customerrecorder"
TABLES = ("issues", "followup_tasks", "opportunities", "issue_citations", "contacts")


def make_backup(raw: Path, output: Path) -> tuple[int, int]:
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        with tarfile.open(raw) as archive:
            for member in archive:
                name = member.name.removeprefix("./")
                if not (name.startswith("databases/") or name.startswith("files/recordings/")):
                    continue
                if not member.isfile() or ".." in Path(name).parts:
                    continue
                target = root / name
                target.parent.mkdir(parents=True, exist_ok=True)
                source = archive.extractfile(member)
                if source is None:
                    continue
                with source, target.open("wb") as destination:
                    shutil.copyfileobj(source, destination)

        database = root / "databases/customer_recorder.db"
        if not database.is_file():
            raise RuntimeError("未找到应用数据库；请确认安装的是可调试的 CustomerRecorder 测试版")
        recordings = sorted((root / "files/recordings").glob("*.m4a"))
        names = {item.name for item in recordings}
        missing_links = 0
        connection = sqlite3.connect(f"file:{database}?mode=ro", uri=True)
        connection.row_factory = sqlite3.Row
        try:
            def rows(sql: str) -> list[dict]:
                return [dict(row) for row in connection.execute(sql)]

            customers = rows("SELECT * FROM customers ORDER BY id")
            meetings = []
            for item in rows("SELECT * FROM meetings ORDER BY id"):
                audio_path = item.pop("audio_path")
                audio = Path(audio_path).name if audio_path else None
                if audio and audio not in names:
                    missing_links += 1
                    audio = None
                item["audio"] = audio
                meetings.append(item)
            data = {"version": 4, "customers": customers, "meetings": meetings}
            for table in TABLES:
                data[table] = rows(f"SELECT * FROM {table} ORDER BY id")
            for item in data["issues"]:
                audio = Path(item["source_audio"]).name if item["source_audio"] else None
                if audio and audio not in names:
                    missing_links += 1
                    audio = None
                item["source_audio"] = audio
        finally:
            connection.close()

        with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED,
                             allowZip64=True) as archive:
            archive.writestr("data.json", json.dumps(data, ensure_ascii=False))
            for recording in recordings:
                archive.write(recording, f"recordings/{recording.name}")
        return len(recordings), missing_links


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="输出的备份 ZIP 路径")
    args = parser.parse_args()
    output = args.output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    raw = output.with_suffix(".raw.tar")
    with raw.open("wb") as destination:
        result = subprocess.run(
            ["adb", "exec-out", "run-as", PACKAGE, "tar", "-cf", "-",
             "databases", "files/recordings"],
            stdout=destination, stderr=subprocess.PIPE, check=False)
    if result.returncode:
        raw.unlink(missing_ok=True)
        raise SystemExit("无法从手机读取应用资料：" + result.stderr.decode(errors="replace"))
    count, missing = make_backup(raw, output)
    print(f"已生成 {output}，包含 {count} 段录音；{missing} 处缺失录音关联已留空。")
    print(f"原始资料另存于 {raw}。请妥善保管这两个含客户资料的文件。")


if __name__ == "__main__":
    main()
