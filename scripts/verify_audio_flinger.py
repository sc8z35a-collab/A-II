#!/usr/bin/env python3
"""
POCO F7 (HyperOS 4 / Android 17) AudioFlinger Pipeline Equivalence Verifier.

Compares Android's internal AudioFlinger state (`adb shell dumpsys media.audio_flinger`)
between a reference system app (Files / Google Photos / Xiaomi Music) and A-II Player
playing the exact same audio or video file.

Usage:
  1) Interactive live capture via ADB (with POCO F7 connected over USB debugging):
       python3 scripts/verify_audio_flinger.py

  2) Offline comparison of two saved dumpsys files:
       python3 scripts/verify_audio_flinger.py --compare ref_dump.txt aii_dump.txt
"""

from __future__ import annotations

import argparse
import dataclasses
import re
import subprocess
import sys
from pathlib import Path
from typing import List, Optional


@dataclasses.dataclass
class ActiveTrackSnapshot:
    thread_type: str
    output_sample_rate: Optional[int]
    output_format: Optional[str]
    track_sample_rate: Optional[int]
    track_format: Optional[str]
    channel_mask: Optional[str]
    volume_lr: Optional[str]
    session_id: Optional[str]
    flags: Optional[str]
    effect_uuids: List[str]


def capture_audio_flinger(adb_bin: str = "adb") -> str:
    proc = subprocess.run(
        [adb_bin, "shell", "dumpsys", "media.audio_flinger"],
        capture_output=True,
        text=True,
        check=True,
    )
    return proc.stdout


def parse_active_media_track(dump_text: str) -> Optional[ActiveTrackSnapshot]:
    """Extracts the first active output thread and active media playback track from dumpsys."""
    thread_blocks = re.split(r"(?=^Output thread 0x)", dump_text, flags=re.MULTILINE)
    for block in thread_blocks:
        if not block.startswith("Output thread 0x"):
            continue
        if "Standby: yes" in block:
            continue

        thread_type_match = re.search(r"Output thread 0x[0-9a-fA-F]+.*type \d+ \(([^)]+)\)", block)
        thread_type = thread_type_match.group(1) if thread_type_match else "UNKNOWN"

        out_sr_match = re.search(r"Sample rate:\s*(\d+)\s*Hz", block)
        output_sr = int(out_sr_match.group(1)) if out_sr_match else None

        out_fmt_match = re.search(r"HAL format:\s*0x[0-9a-fA-F]+\s*\(([^)]+)\)", block)
        output_fmt = out_fmt_match.group(1) if out_fmt_match else None

        # Active tracks lines typically contain "yes" in the Active column
        track_line = None
        for line in block.splitlines():
            stripped = line.strip()
            if re.search(r"\byes\b", stripped) and re.search(r"\b(44100|48000|88200|96000|192000)\b", stripped):
                track_line = stripped
                break

        if track_line is None:
            continue

        # Standard Android AudioFlinger track columns:
        # ... Flags(hex) Format(hex) ChnMask(hex) SRate(int) ST Usg CT G_dB L_dB R_dB VS_dB ...
        cols_match = re.search(
            r"(0x[0-9a-fA-F]+)\s+(0x[0-9a-fA-F]+)\s+(0x[0-9a-fA-F]+)\s+"
            r"(8000|16000|22050|24000|32000|44100|48000|88200|96000|176400|192000)\b(.*)",
            track_line,
        )
        if cols_match:
            track_fmt = cols_match.group(2)
            channel_mask = cols_match.group(3)
            track_sr = int(cols_match.group(4))
            tail = cols_match.group(5)
            # Extract Gain / Left / Right / VolumeShaper dB tuple after SRate ST Usg CT
            vol_nums = re.findall(r"(?:-?\d+\.\d+|-?inf)", tail)
            if len(vol_nums) >= 3:
                volume_lr = f"G={vol_nums[0]} L={vol_nums[1]} R={vol_nums[2]}"
            elif len(vol_nums) >= 2:
                volume_lr = f"L={vol_nums[0]} R={vol_nums[1]}"
            else:
                volume_lr = None
        else:
            sr_match = re.search(
                r"\b(8000|16000|22050|24000|32000|44100|48000|88200|96000|176400|192000)\b",
                track_line,
            )
            track_sr = int(sr_match.group(1)) if sr_match else output_sr
            track_fmt = output_fmt
            channel_mask = None
            volume_lr = None

        sess_match = re.search(r"Session\s+(\d+)", block)
        session_id = sess_match.group(1) if sess_match else None

        flags_match = re.search(r"Output flags:\s*(.+)", block)
        flags = flags_match.group(1).strip() if flags_match else None

        effect_uuids = sorted(
            set(re.findall(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}", block))
        )

        return ActiveTrackSnapshot(
            thread_type=thread_type,
            output_sample_rate=output_sr,
            output_format=output_fmt,
            track_sample_rate=track_sr,
            track_format=track_fmt,
            channel_mask=channel_mask,
            volume_lr=volume_lr,
            session_id=session_id,
            flags=flags,
            effect_uuids=effect_uuids,
        )
    return None


def compare_snapshots(ref: ActiveTrackSnapshot, aii: ActiveTrackSnapshot) -> bool:
    checks = [
        ("Output Thread Type", ref.thread_type, aii.thread_type),
        ("HAL Output Sample Rate (Hz)", ref.output_sample_rate, aii.output_sample_rate),
        ("HAL Output Format", ref.output_format, aii.output_format),
        ("Track Sample Rate (Hz)", ref.track_sample_rate, aii.track_sample_rate),
        ("Track PCM Format", ref.track_format, aii.track_format),
        ("Track Volume L/R Scaling", ref.volume_lr, aii.volume_lr),
        ("Output Flags", ref.flags, aii.flags),
        ("Active Effect Chain UUIDs", ref.effect_uuids, aii.effect_uuids),
    ]

    print("\n=== POCO F7 / Android AudioFlinger 経路同一性 比較レポート ===")
    print(f"{'項目':<30} | {'純正アプリ (基準)':<24} | {'A-II Player':<24} | 判定")
    print("-" * 92)
    all_match = True
    for name, ref_val, aii_val in checks:
        matched = ref_val == aii_val
        if not matched:
            all_match = False
        status = "MATCH" if matched else "DIFF"
        print(f"{name:<30} | {str(ref_val):<24} | {str(aii_val):<24} | {status}")

    print("-" * 92)
    if all_match:
        print("総合判定: PASS — OS内部のオーディオ経路・サンプルレート・形式・ゲイン・エフェクトが完全一致")
    else:
        print("総合判定: DIFF — 一部項目に差異あり（端末音量・Dolby Atmos設定・対象ファイルが同一か確認してください）")
    return all_match


def main() -> int:
    parser = argparse.ArgumentParser(description="Verify AudioFlinger pipeline equivalence on POCO F7")
    parser.add_argument(
        "--compare",
        nargs=2,
        metavar=("REF_DUMP", "AII_DUMP"),
        help="Compare two previously captured dumpsys media.audio_flinger text files",
    )
    parser.add_argument("--adb", default="adb", help="Path to adb binary")
    args = parser.parse_args()

    if args.compare:
        ref_text = Path(args.compare[0]).read_text(encoding="utf-8", errors="replace")
        aii_text = Path(args.compare[1]).read_text(encoding="utf-8", errors="replace")
    else:
        print("[Step 1/2] POCO F7で純正アプリ（Files / Googleフォト / 純正音楽）で対象ファイルを再生してください。")
        input("再生中に Enter を押すと AudioFlinger 状態をキャプチャします...")
        ref_text = capture_audio_flinger(args.adb)
        Path("audio_flinger_reference.txt").write_text(ref_text, encoding="utf-8")
        print("  -> audio_flinger_reference.txt に保存しました。")

        print("\n[Step 2/2] 同じ音量・同じ設定のまま、A-II Player で同一ファイルを再生してください。")
        input("再生中に Enter を押すと AudioFlinger 状態をキャプチャします...")
        aii_text = capture_audio_flinger(args.adb)
        Path("audio_flinger_aii.txt").write_text(aii_text, encoding="utf-8")
        print("  -> audio_flinger_aii.txt に保存しました。")

    ref_snap = parse_active_media_track(ref_text)
    aii_snap = parse_active_media_track(aii_text)

    if ref_snap is None:
        print("エラー: 基準ダンプからアクティブな再生トラックを検出できませんでした。", file=sys.stderr)
        return 2
    if aii_snap is None:
        print("エラー: A-II Player ダンプからアクティブな再生トラックを検出できませんでした。", file=sys.stderr)
        return 2

    return 0 if compare_snapshots(ref_snap, aii_snap) else 1


if __name__ == "__main__":
    raise SystemExit(main())
