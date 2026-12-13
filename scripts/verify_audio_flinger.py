#!/usr/bin/env python3
"""
Android AudioFlinger Pipeline Equivalence Verifier.

Compares Android's internal AudioFlinger state (`adb shell dumpsys media.audio_flinger`)
between a reference player app and A-II Player playing the exact same audio or video file.

Key guarantees:
- Filters active tracks by target PID (resolved via `adb shell pidof` in live mode or
  explicit `--aii-pid` / `--ref-pid` flags in offline mode) so unrelated system/notification
  tracks are never mistaken for A-II Player.
- Supports all standard PCM sample rates (8 kHz .. 384 kHz).
- Never reports MATCH when either side failed to parse (None == None is strictly UNKNOWN/FAIL).

Usage:
  1) Interactive live capture via ADB:
       python3 scripts/verify_audio_flinger.py

  2) Offline comparison of two saved dumpsys files:
       python3 scripts/verify_audio_flinger.py --compare ref_dump.txt aii_dump.txt [--ref-pid PID] [--aii-pid PID]
"""

from __future__ import annotations

import argparse
import dataclasses
import re
import subprocess
import sys
from pathlib import Path
from typing import List, Optional

STANDARD_SAMPLE_RATES = (
    "8000|11025|12000|16000|22050|24000|32000|44100|48000|64000|"
    "88200|96000|176400|192000|352800|384000"
)
TRACK_SR_RE = re.compile(rf"\b({STANDARD_SAMPLE_RATES})\b")
TRACK_COLS_RE = re.compile(
    r"(0x[0-9a-fA-F]+)\s+(0x[0-9a-fA-F]+)\s+(0x[0-9a-fA-F]+)\s+"
    rf"({STANDARD_SAMPLE_RATES})\b(.*)"
)
ACTIVE_TRACK_PREFIX_RE = re.compile(
    r"^\s*(?:\S+\s+)?(yes)\s+(\d+)\s+(\d+)",
    re.IGNORECASE,
)


@dataclasses.dataclass
class ActiveTrackSnapshot:
    thread_type: Optional[str]
    client_pid: Optional[int]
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


def query_package_pids(package_name: str, adb_bin: str = "adb") -> List[int]:
    proc = subprocess.run(
        [adb_bin, "shell", "pidof", package_name],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        return []
    pids: List[int] = []
    for tok in proc.stdout.strip().split():
        if tok.isdigit():
            pids.append(int(tok))
    return pids


def _extract_track_pid_and_session(line: str) -> tuple[Optional[int], Optional[str]]:
    # Typical AudioFlinger track columns:
    # "  yes  12345  67  ..." OR "  42  yes  12345  67  ..."
    m = ACTIVE_TRACK_PREFIX_RE.match(line)
    if m:
        return int(m.group(2)), m.group(3)
    return None, None


def parse_active_media_track(
    dump_text: str,
    target_pids: Optional[List[int]] = None,
) -> Optional[ActiveTrackSnapshot]:
    """Extracts the matching active output thread and active media playback track from dumpsys."""
    thread_blocks = re.split(r"(?=^Output thread 0x)", dump_text, flags=re.MULTILINE)
    pid_set = set(target_pids) if target_pids is not None else None
    candidate: Optional[ActiveTrackSnapshot] = None

    for block in thread_blocks:
        if not block.startswith("Output thread 0x"):
            continue
        if "Standby: yes" in block:
            continue

        thread_type_match = re.search(
            r"Output thread 0x[0-9a-fA-F]+.*type \d+ \(([^)]+)\)", block
        )
        thread_type = thread_type_match.group(1) if thread_type_match else None

        out_sr_match = re.search(r"Sample rate:\s*(\d+)\s*Hz", block)
        output_sr = int(out_sr_match.group(1)) if out_sr_match else None

        out_fmt_match = re.search(
            r"HAL format:\s*0x[0-9a-fA-F]+\s*\(([^)]+)\)", block
        )
        output_fmt = out_fmt_match.group(1) if out_fmt_match else None

        matched_line: Optional[str] = None
        matched_pid: Optional[int] = None
        matched_session: Optional[str] = None

        for line in block.splitlines():
            stripped = line.strip()
            if not re.search(r"\byes\b", stripped):
                continue
            if not TRACK_SR_RE.search(stripped):
                continue

            line_pid, line_session = _extract_track_pid_and_session(stripped)
            if line_pid is None or (pid_set is not None and line_pid not in pid_set):
                continue
            if matched_line is not None or candidate is not None:
                # During a handoff multiple tracks can share a PID. Never guess which is audible.
                return None

            matched_line = stripped
            matched_pid = line_pid
            matched_session = line_session

        if matched_line is None:
            continue

        # Standard Android AudioFlinger track columns:
        # ... Flags(hex) Format(hex) ChnMask(hex) SRate(int) ST Usg CT G_dB L_dB R_dB VS_dB ...
        cols_match = TRACK_COLS_RE.search(matched_line)
        if cols_match:
            track_fmt: Optional[str] = cols_match.group(2)
            channel_mask: Optional[str] = cols_match.group(3)
            track_sr: Optional[int] = int(cols_match.group(4))
            tail = cols_match.group(5)
            vol_nums = re.findall(r"(?:-?\d+\.\d+|-?inf)", tail)
            if len(vol_nums) >= 3:
                volume_lr: Optional[str] = (
                    f"G={vol_nums[0]} L={vol_nums[1]} R={vol_nums[2]}"
                )
            elif len(vol_nums) >= 2:
                volume_lr = f"L={vol_nums[0]} R={vol_nums[1]}"
            else:
                volume_lr = None
        else:
            # Do NOT fabricate track_fmt from output_fmt when track columns fail to parse
            sr_match = TRACK_SR_RE.search(matched_line)
            track_sr = int(sr_match.group(1)) if sr_match else None
            track_fmt = None
            channel_mask = None
            volume_lr = None

        flags_match = re.search(r"Output flags:\s*(.+)", block)
        flags = flags_match.group(1).strip() if flags_match else None

        effect_uuids = sorted(
            set(
                re.findall(
                    r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
                    block,
                )
            )
        )

        candidate = ActiveTrackSnapshot(
            thread_type=thread_type,
            client_pid=matched_pid,
            output_sample_rate=output_sr,
            output_format=output_fmt,
            track_sample_rate=track_sr,
            track_format=track_fmt,
            channel_mask=channel_mask,
            volume_lr=volume_lr,
            session_id=matched_session,
            flags=flags,
            effect_uuids=effect_uuids,
        )
    return candidate


def compare_snapshots(ref: ActiveTrackSnapshot, aii: ActiveTrackSnapshot) -> bool:
    checks = [
        ("Output Thread Type", ref.thread_type, aii.thread_type),
        ("HAL Output Sample Rate (Hz)", ref.output_sample_rate, aii.output_sample_rate),
        ("HAL Output Format", ref.output_format, aii.output_format),
        ("Track Sample Rate (Hz)", ref.track_sample_rate, aii.track_sample_rate),
        ("Track PCM Format", ref.track_format, aii.track_format),
        ("Track Channel Mask", ref.channel_mask, aii.channel_mask),
        ("Track Volume L/R Scaling", ref.volume_lr, aii.volume_lr),
        ("Output Flags", ref.flags, aii.flags),
        ("Active Effect Chain UUIDs", ref.effect_uuids, aii.effect_uuids),
    ]

    print("\n=== Android AudioFlinger 経路同一性 比較レポート ===")
    print(f"検出PID: 基準={ref.client_pid} / A-II Player={aii.client_pid}")
    print(f"{'項目':<30} | {'基準アプリ':<24} | {'A-II Player':<24} | 判定")
    print("-" * 94)
    all_match = True
    for name, ref_val, aii_val in checks:
        if ref_val in (None, "", "UNKNOWN") or aii_val in (None, "", "UNKNOWN"):
            all_match = False
            status = "UNKNOWN"
        elif ref_val == aii_val:
            status = "MATCH"
        else:
            all_match = False
            status = "DIFF"
        print(f"{name:<30} | {str(ref_val):<24} | {str(aii_val):<24} | {status}")

    print("-" * 94)
    if all_match:
        print("総合判定: PASS — 取得した経路情報が一致（PCMサンプルやDAC出力の一致は未検証）")
    else:
        print("総合判定: FAIL — 差異または未取得(UNKNOWN)項目あり（対象PID・端末音量・Dolby設定・同一ファイルか確認してください）")
    return all_match


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Verify Android AudioFlinger pipeline equivalence against a reference app"
    )
    parser.add_argument(
        "--compare",
        nargs=2,
        metavar=("REF_DUMP", "AII_DUMP"),
        help="Compare two previously captured dumpsys media.audio_flinger text files",
    )
    parser.add_argument("--adb", default="adb", help="Path to adb binary")
    parser.add_argument(
        "--aii-package",
        default="com.aii.player",
        help="Android package name for A-II Player PID filtering in live ADB mode",
    )
    parser.add_argument(
        "--ref-pid",
        type=int,
        default=None,
        help="Optional PID filter for the reference app track",
    )
    parser.add_argument(
        "--aii-pid",
        type=int,
        default=None,
        help="Optional PID filter for the A-II Player track",
    )
    args = parser.parse_args()

    ref_pids: Optional[List[int]] = [args.ref_pid] if args.ref_pid is not None else None
    aii_pids: Optional[List[int]] = [args.aii_pid] if args.aii_pid is not None else None

    if args.compare:
        ref_text = Path(args.compare[0]).read_text(encoding="utf-8", errors="replace")
        aii_text = Path(args.compare[1]).read_text(encoding="utf-8", errors="replace")
    else:
        print("[Step 1/2] 基準アプリ（純正プレイヤー等）で対象ファイルを再生してください。")
        input("再生中に Enter を押すと AudioFlinger 状態をキャプチャします...")
        ref_text = capture_audio_flinger(args.adb)
        Path("audio_flinger_reference.txt").write_text(ref_text, encoding="utf-8")
        print("  -> audio_flinger_reference.txt に保存しました。")

        print("\n[Step 2/2] 同じ音量・同じ設定のまま、A-II Player で同一ファイルを再生してください。")
        input("再生中に Enter を押すと AudioFlinger 状態をキャプチャします...")
        if aii_pids is None:
            resolved = query_package_pids(args.aii_package, args.adb)
            if not resolved:
                print(
                    f"エラー: {args.aii_package} の稼働中PIDを取得できませんでした（アプリが再生中か確認してください）。",
                    file=sys.stderr,
                )
                return 2
            aii_pids = resolved
        aii_text = capture_audio_flinger(args.adb)
        Path("audio_flinger_aii.txt").write_text(aii_text, encoding="utf-8")
        print("  -> audio_flinger_aii.txt に保存しました。")

    ref_snap = parse_active_media_track(ref_text, target_pids=ref_pids)
    aii_snap = parse_active_media_track(aii_text, target_pids=aii_pids)

    if ref_snap is None:
        print("エラー: 基準ダンプから再生トラックを一意に検出できませんでした。PIDと同時再生を確認してください。", file=sys.stderr)
        return 2
    if aii_snap is None:
        print("エラー: A-II Player ダンプから再生トラックを一意に検出できませんでした。PIDと同時再生を確認してください。", file=sys.stderr)
        return 2

    return 0 if compare_snapshots(ref_snap, aii_snap) else 1


if __name__ == "__main__":
    raise SystemExit(main())
