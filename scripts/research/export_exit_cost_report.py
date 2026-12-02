#!/usr/bin/env python3
"""Export the pre-V73 cost screen from a read-only MySQL login path.

Run from the repository root immediately before upgrading an existing V62+ installation:
  python3 scripts/research/export_exit_cost_report.py --login-path=quant-readonly --database=OKX > filtered-agents.csv

The baseline uses the published fallback fees and slippage. After upgrading, use
My Agents > Download cost report for current account fees and configured overrides.
"""
import argparse
import csv
import io
from pathlib import Path
import subprocess
import sys


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--login-path", required=True, help="mysql client login path with read-only access")
    parser.add_argument("--database", required=True, help="schema containing quant_trading_agent")
    args = parser.parse_args()
    sql = Path(__file__).with_name("single_symbol_exit_cost_migration.sql").read_text()
    result = subprocess.run(
        ["mysql", f"--login-path={args.login_path}", f"--database={args.database}", "--batch", "--column-names"],
        input="START TRANSACTION READ ONLY;\n" + sql + "\nCOMMIT;",
        capture_output=True, text=True,
    )
    if result.returncode:
        sys.exit("MySQL did not complete the migration report. Check the read-only login path and V62+ schema.")
    reader = csv.reader(io.StringIO(result.stdout), delimiter="\t", quoting=csv.QUOTE_NONE)
    if next(reader, []) != ["scanned_agents", "filtered_agents"]:
        sys.exit("Missing migration summary")
    scanned, filtered = map(int, next(reader))
    header = next(reader, [])
    columns = ["agent_id", "symbol", "r_pct", "fee_pct", "fee_source", "slip_pct",
               "c_pct", "required_r_pct", "recommended_r_pct", "reason"]
    # Some batch clients suppress the header for an empty result set.
    if not header and filtered == 0:
        header = columns
    if header != columns:
        sys.exit("Missing migration report headers")
    rows = list(reader)
    if len(rows) != filtered or any(len(row) != len(columns) for row in rows):
        sys.exit("Incomplete migration report")
    writer = csv.writer(sys.stdout)
    writer.writerow(header)
    writer.writerows(rows)
    print(f"scanned={scanned} filtered={filtered} fee_source=SYSTEM_FALLBACK", file=sys.stderr)


if __name__ == "__main__":
    main()
