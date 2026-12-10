"""Run an isolated PostgreSQL indexing experiment with synthetic fitness data.

Connection settings are read from PostgreSQL's standard PG* environment variables.
The script creates only TEMP tables and never writes to fitness_club tables.
"""

from __future__ import annotations

import csv
import json
import os
import shutil
import statistics
import subprocess
from datetime import datetime
from pathlib import Path


ROOT = Path(__file__).resolve().parent
RAW = ROOT / "experiment_raw.csv"
SUMMARY = ROOT / "experiment_summary.csv"
PLANS = ROOT / "experiment_plans.txt"
SIZES = (1_000, 10_000, 100_000)
REPEATS = 5

QUERIES = {
    "member_exact_name": "SELECT id FROM bench_members WHERE lower(full_name) = lower('{target}')",
    "booking_week_range": (
        "SELECT id FROM bench_bookings WHERE session_at >= TIMESTAMPTZ '2025-01-01 00:00:00+00' "
        "AND session_at < TIMESTAMPTZ '2025-01-08 00:00:00+00' ORDER BY session_at LIMIT 100"
    ),
}


def sql_for_size(n: int) -> tuple[str, list[tuple[str, str, int]]]:
    target_id = max(1, round(n * 0.53719))
    statements = [
        "\\set ON_ERROR_STOP on",
        "SET max_parallel_workers_per_gather = 0;",
        "SET jit = off;",
        f"CREATE TEMP TABLE bench_members AS SELECT id::bigint, 'Member ' || id AS full_name FROM generate_series(1, {n}) id;",
        f"CREATE TEMP TABLE bench_bookings AS SELECT id::bigint, TIMESTAMPTZ '2025-01-01 00:00:00+00' + ((id - 1) % 365) * INTERVAL '1 day' AS session_at FROM generate_series(1, {n}) id;",
        "ANALYZE bench_members;",
        "ANALYZE bench_bookings;",
    ]
    targets: list[tuple[str, str, int]] = []

    def add_runs(condition: str, reps: int) -> None:
        for query_name, template in QUERIES.items():
            sql = template.format(target=f"Member {target_id}")
            for rep in range(0, reps + 1):  # repeat 0 is a warm-up, excluded from metrics
                statements.append(f"EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON, TIMING ON) {sql};")
                targets.append((condition, query_name, rep))

    add_runs("without_index", REPEATS)
    statements += [
        "CREATE INDEX bench_members_lower_name_idx ON bench_members (lower(full_name));",
        "CREATE INDEX bench_bookings_session_idx ON bench_bookings (session_at);",
        "ANALYZE bench_members;",
        "ANALYZE bench_bookings;",
    ]
    add_runs("with_index", REPEATS)
    return "\n".join(statements), targets


def parse_plans(output: str) -> list[dict]:
    decoder = json.JSONDecoder()
    plans = []
    pos = 0
    while True:
        start = output.find("[", pos)
        if start < 0:
            break
        try:
            value, end = decoder.raw_decode(output[start:])
        except json.JSONDecodeError:
            pos = start + 1
            continue
        if isinstance(value, list) and value and isinstance(value[0], dict) and "Plan" in value[0]:
            plans.append(value[0])
        pos = start + end
    return plans


def flatten_nodes(node: dict) -> list[str]:
    result = [str(node.get("Node Type", "Unknown"))]
    for child in node.get("Plans", []):
        result.extend(flatten_nodes(child))
    return result


def main() -> None:
    psql = shutil.which("psql") or r"C:\Program Files\PostgreSQL\18\bin\psql.exe"
    if not Path(psql).exists():
        raise SystemExit("psql was not found. Install PostgreSQL client or update the psql path.")
    env = os.environ.copy()
    env.setdefault("PGHOST", "localhost")
    env.setdefault("PGPORT", "5432")
    env.setdefault("PGUSER", "postgres")
    env.setdefault("PGDATABASE", "fitness_club")

    raw_rows = []
    plan_lines = [
        "Isolated indexing experiment — PostgreSQL EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)",
        f"Run time: {datetime.now().isoformat(timespec='seconds')}",
        "Only temporary synthetic tables were created; application tables were not modified.",
        "Warm-up executions are retained in the plans file but excluded from metrics.",
        "",
    ]

    for n in SIZES:
        sql, targets = sql_for_size(n)
        proc = subprocess.run(
            [psql, "-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1"],
            input=sql,
            text=True,
            capture_output=True,
            env=env,
            encoding="utf-8",
            errors="replace",
        )
        if proc.returncode:
            raise SystemExit(f"psql failed for {n} rows (exit {proc.returncode}):\n{proc.stderr}\n{proc.stdout}")
        plans = parse_plans(proc.stdout)
        if len(plans) != len(targets):
            raise SystemExit(f"Expected {len(targets)} plans for {n} rows, parsed {len(plans)}. Raw output: {proc.stdout[:2000]}")

        plan_lines.extend([f"===== DATASET {n} =====", proc.stdout, ""])
        for (condition, query_name, rep), plan in zip(targets, plans):
            root = plan["Plan"]
            nodes = ", ".join(flatten_nodes(root))
            raw_rows.append({
                "rows": n,
                "query": query_name,
                "condition": condition,
                "repeat": rep,
                "execution_ms": float(plan["Execution Time"]),
                "planning_ms": float(plan.get("Planning Time", 0.0)),
                "plan_nodes": nodes,
                "shared_hit_blocks": int(root.get("Shared Hit Blocks", 0)),
                "shared_read_blocks": int(root.get("Shared Read Blocks", 0)),
            })

    with RAW.open("w", newline="", encoding="utf-8-sig") as f:
        writer = csv.DictWriter(f, fieldnames=list(raw_rows[0]))
        writer.writeheader()
        writer.writerows(raw_rows)
    PLANS.write_text("\n".join(plan_lines), encoding="utf-8")

    summary_rows = []
    for n in SIZES:
        for query_name in QUERIES:
            stats = {}
            for condition in ("without_index", "with_index"):
                vals = [r["execution_ms"] for r in raw_rows if r["rows"] == n and r["query"] == query_name and r["condition"] == condition and r["repeat"] > 0]
                stats[condition] = vals
                summary_rows.append({
                    "rows": n,
                    "query": query_name,
                    "condition": condition,
                    "repeats": len(vals),
                    "mean_ms": statistics.mean(vals),
                    "median_ms": statistics.median(vals),
                    "min_ms": min(vals),
                    "max_ms": max(vals),
                    "stdev_ms": statistics.stdev(vals),
                    "plan_nodes": "; ".join(sorted({r["plan_nodes"] for r in raw_rows if r["rows"] == n and r["query"] == query_name and r["condition"] == condition and r["repeat"] > 0})),
                    "percent_reduction": "",
                    "speedup": "",
                })
            baseline = statistics.mean(stats["without_index"])
            indexed = statistics.mean(stats["with_index"])
            for row in summary_rows[-2:]:
                if row["condition"] == "with_index":
                    row["percent_reduction"] = (baseline - indexed) / baseline * 100 if baseline else 0
                    row["speedup"] = baseline / indexed if indexed else "inf"

    with SUMMARY.open("w", newline="", encoding="utf-8-sig") as f:
        writer = csv.DictWriter(f, fieldnames=list(summary_rows[0]))
        writer.writeheader()
        writer.writerows(summary_rows)
    print(f"Completed: {RAW}")
    print(f"Summary:   {SUMMARY}")
    print(f"Plans:     {PLANS}")
    for row in summary_rows:
        print(f"{row['rows']:>6} | {row['query']:<22} | {row['condition']:<13} | mean={row['mean_ms']:.4f} ms | {row['plan_nodes']}")


if __name__ == "__main__":
    main()
