-- CSV export (before V73): python3 scripts/research/export_exit_cost_report.py --login-path=quant-readonly --database=OKX > filtered-agents.csv
-- Read-only pre-V73 baseline, for the default published policy. The live account report
-- resolves configured overrides and the current account's taker fee. All fields are percent points.
SELECT COUNT(*) AS scanned_agents,
       COALESCE(SUM(CASE WHEN (CASE WHEN sl_pct > 0 THEN sl_pct ELSE 0.40 END) <
            CASE WHEN UPPER(active_symbol) = 'BTC-USDT-SWAP' THEN 0.36 ELSE 0.60 END
            THEN 1 ELSE 0 END), 0) AS filtered_agents
FROM quant_trading_agent
WHERE mode = 'SINGLE_SYMBOL' AND run_mode = 'AUTO' AND active_symbol IS NOT NULL AND TRIM(active_symbol) <> '';

WITH baseline AS (
    SELECT id AS agent_id, active_symbol AS symbol, (CASE WHEN sl_pct > 0 THEN sl_pct ELSE 0.40 END) AS r_pct,
           0.05 AS fee_pct,
           CASE WHEN UPPER(active_symbol) = 'BTC-USDT-SWAP' THEN 0.01 ELSE 0.05 END AS slip_pct
    FROM quant_trading_agent
    WHERE mode = 'SINGLE_SYMBOL' AND run_mode = 'AUTO' AND active_symbol IS NOT NULL AND TRIM(active_symbol) <> ''
), costs AS (
    SELECT baseline.*, 2 * (fee_pct + slip_pct) AS c_pct FROM baseline
)
SELECT agent_id, symbol, r_pct, fee_pct, 'SYSTEM_FALLBACK' AS fee_source,
       slip_pct, c_pct, 3 * c_pct AS required_r_pct, CEILING(3 * c_pct * 100) / 100.0 AS recommended_r_pct,
       'R_BELOW_THREE_TIMES_COST' AS reason
FROM costs WHERE r_pct < 3 * c_pct ORDER BY agent_id;
