#!/usr/bin/env python3
"""
P2 离线后验研究脚本模板（pandas）
用途：读取 PostHocCsvExporter 导出的 CSV，按流动性分层与手续费/滑点敏感性统计 1/3/5/10m 净收益，
为 P5 决定规则方向（顺势 / 反转 / 条件切换）提供数据依据。

用法：
    python3 scripts/research/posthoc_analysis.py --csv data/posthoc_samples.csv --extra-cost-bps 0
"""
import argparse
import sys
import pandas as pd


HORIZONS = [1, 3, 5, 10]


def summarize(series: pd.Series) -> dict:
    clean = series.dropna()
    if clean.empty:
        return {"n": 0}
    wins = clean[clean > 0]
    losses = clean[clean < 0]
    win_rate = len(wins) / len(clean)
    loss_abs = losses.abs().sum()
    pf = wins.sum() / loss_abs if loss_abs > 0 else float("inf")
    return {
        "n": len(clean),
        "win_rate": round(win_rate, 4),
        "mean_bps": round(clean.mean(), 2),
        "p10_bps": round(clean.quantile(0.10), 2),
        "median_bps": round(clean.median(), 2),
        "p90_bps": round(clean.quantile(0.90), 2),
        "profit_factor": round(pf, 3),
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="OKX P2 Post-Hoc Opportunity Analysis")
    parser.add_argument("--csv", required=True, help="Path to exported posthoc CSV")
    parser.add_argument("--extra-cost-bps", type=float, default=0.0,
                        help="Additional stress-test round-trip cost in bps")
    args = parser.parse_args()

    df = pd.read_csv(args.csv)
    if df.empty:
        print("CSV is empty.", file=sys.stderr)
        return 1

    rows = []
    for tier in ["ALL", "HIGH", "MID", "LOW"]:
        sub = df if tier == "ALL" else df[df["liquidity_tier"] == tier]
        if sub.empty:
            continue
        for h in HORIZONS:
            for side in ["long", "short"]:
                col = f"{side}_net_{h}m_bps"
                if col not in sub.columns:
                    continue
                stats = summarize(sub[col] - args.extra_cost_bps)
                if stats["n"] > 0:
                    rows.append({"tier": tier, "horizon_m": h, "side": side.upper(), **stats})

    out = pd.DataFrame(rows)
    print(out.to_string(index=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
