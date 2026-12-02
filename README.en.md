# Quant Assistant · OKX USDT Perpetual Futures Terminal

[简体中文](README.md)

Quant Assistant is a multi-user trading console for OKX USDT perpetual futures. It provides market-wide opportunity scanning, fixed-symbol Agents, account and position management, and records from entry decisions through settlement.

## Trading workflows

| Workflow | Where to start | How it works |
| --- | --- | --- |
| Market scan | **OKX Contracts** | The shared scan screens instruments for liquidity, price and volume structure, and trading eligibility. Composite scores and V2 rankings help compare opportunities. Scan-based Agents consume the shared results, apply model analysis and risk and execution checks, and then simulate, queue for confirmation, or submit orders according to their mode. |
| Fixed-symbol Agent | **My Agents** | The creation form binds one USDT perpetual instrument, such as `BTC-USDT-SWAP`. The Agent uses that instrument's real-time data and runs within its direction, margin, and leverage settings. It manages an existing position before looking for another entry. |

## How OKX contracts are selected

**OKX Contracts** displays the latest published scan in compact cards, with a default limit of 20. The V2 scanner starts with active USDT crypto perpetuals. By default it requires valid market-cap data of at least USD 20 million, screens for a maximum 24-hour price range of 40%, and checks the live book for a spread of at most 0.08% and at least 5,000 USDT of depth on each side near the midpoint.

The base configuration publishes up to 20 candidates and allocates three times that number (60) for deep analysis per round. Set `QUANT_AGENT_DEEP_ANALYSIS_LIMIT` to override the analysis limit. Existing entry intents get priority for refresh. The remaining slots cover leaders by 24-hour turnover and a rotating sample. Publication prioritizes existing intents, trade-ready candidates, those waiting for a trigger, and observation-only candidates, in that order. Within each tier, the ranking uses 95% of the V2 ranking score plus 5% of the raw liquidity score. A round can publish fewer than 20. Agents check entry requirements separately.

The V2 ranking weights are capital flow (25), derivatives (20), relative strength (15), market structure (15), volume quality (10), breakout (10), and news (5). Missing data for applicable dimensions lowers the ranking score. The all-time-high breakout dimension applies only to non-bearish candidates.

Each card shows a raw liquidity score from 0 to 100. It combines 24-hour turnover (40%), a spread-and-depth assessment (30%), and book depth (30%). Liquidity contributes 25% of the composite score.

## From rehearsal to order execution

1. Sign in and check the server trading mode, emergency-stop status, and legacy global auto-trading switch under **System Controls**. The server mode selects the OKX environment and the Agent mode selects how the Agent executes.
2. Create a fixed-symbol Agent in **My Agents** and choose an instrument, direction, fixed margin, and target leverage. Use `PAPER` to rehearse Agent decisions, positions, and settlement locally without submitting OKX orders. The fixed-symbol editor also offers `AUTO`. Scan-based Agents support `MANUAL_CONFIRM` for queuing orders for review.
3. To submit OKX demo orders, run the server in `DEMO`, bind matching OKX demo credentials under **Account Linking**, and select `AUTO`. Scan-based Agents use an enabled personal model profile from **LLM API**. Fixed-symbol Agents can use that profile and can fall back to market indicators when the model is unavailable.
4. Once started, check market connectivity, positions, decision traces, and per-instrument trade records in **My Agents**. The decision trace explains when market data, budget, or risk checks block an entry. A manual run can bypass the initial wait for a fixed-symbol Agent. Server-side submission permissions and execution checks still apply.

The base application configuration disables fixed-symbol scheduling and the real-time WebSocket. Set `QUANT_SINGLE_SYMBOL_ENABLED=true` and `QUANT_REALTIME_WS_ENABLED=true` when launching the application directly. For Compose, follow the startup example below. [Application settings](src/main/resources/application.yml) · [Agent page](frontend/src/pages/AgentsPage.tsx)

When creating or editing a fixed-symbol Agent in **My Agents**, choose **Follow AI** or **Reverse AI** for that Agent. New Agents default to Follow AI. On upgrade, existing Agents inherit their owner’s previous setting. A change applies at the Agent’s next entry analysis in paper, demo, or live trading. Reverse AI sells bullish model signals and buys bearish ones, mirroring protection prices at the same risk distance. A conflict with the agent’s direction limit skips the signal. Rule-based fallback signals keep their original direction. Trade history shows signal source, original model direction, selected mode and executed side. Open positions and submitted entries retain their original plan.

## Budget, positions, and protection

- Fixed margin caps the budget for an entry. The next budget is the smaller of the initial margin and remaining equity, which is calculated from the initial margin and cumulative realized P&L. Exhausting the budget automatically pauses the Agent.
- For an OKX entry, the engine uses the smaller of the Agent’s current budget and spendable USDT reported by OKX, with a fee buffer. Contract value, minimum and lot sizes, the market-order cap, effective leverage, and the exchange’s maximum size for the buy or sell direction constrain the number of contracts. Use fills and position records to see actual exposure.
- New OKX demo and live fixed-symbol entries freeze their exit settings. Agent overrides take precedence over instrument settings and system defaults. Set Maximum loss per trade in the fixed-margin and leverage section when creating or editing a fixed-symbol Agent (0.2%–100%, default 1.5%). Changes apply to new automatic entries. Sizing caps initial notional at the Agent’s equity times its single-trade loss limit divided by the sum of the stop distance fraction and round-trip cost fraction. Margin, available balance, market depth, contract increments, and exchange size limits also apply.
- Round-trip cost `C = 2 × fee rate + 2 × slippage rate`. The entry filter uses the account’s contract taker fee, falling back to 0.05%. Default one-way slippage is 0.01% for BTC and 0.05% for other instruments. The advisor receives the current 3C floor and proposes a stop from market data (0.3%–1.5%). Missing or wrong-side suggestions fall back to 1.2 × ATR14 and then the configured fallback R when ATR is unavailable. At each submission attempt the engine applies the wider of the proposed distance and 3C to the executable quote, rounds the stop outward to the exchange tick and sizes using that final distance. Entries require a positive first target after cost and clearance from the estimated isolated liquidation price using current maintenance tiers and effective leverage. The default clearance is 0.10% of the entry price.
- For a confirmed entry, 1R is the distance between the actual average fill and the initial stop. The default ladder places post-only limits for 30% each at +1R and +2R. A mark-triggered market exit at +3R closes the remaining position. One mark-triggered stop covers the entire residual. Touching the first or second mark threshold advances protection even when the corresponding maker order is still unfilled. TP1 targets whole-trade break-even and TP2 locks at least +1R. A crossed break-even stop requests an immediate reduce-only market exit. Partial fills resize coverage. Finalization requires confirmation of a flat position and terminal owned orders.
- After a mark-feed interruption, completed one-minute bars entirely after entry can establish a touch. In the minute containing the entry, only time-stamped post-fill observations or confirmed executions can establish the sequence.
- Whole-trade break-even uses `g = C − realized net USDT / (initial notional USDT × remaining fraction)`. The long stop is `E × (1 + g)` and the short stop is `E × (1 − g)`. Actual net proceeds include allocated entry fees and signed exit fees or rebates. When both early allocations are below minimum size, the single target defaults to level 3 (`single_tp_level`). Mark thresholds can still advance the stop. Post-only rejections default to two retries within 0.05% of the target, then an alert and a mark-triggered market fallback at the original target. If already crossed, the fallback requests a reduce-only market exit.
- Current Orders identifies strategy exits in both ordinary and conditional order sections. The Agent’s trade history shows executed exits, slippage, fees, funding and actual versus theoretical net P&L. Unknown attribution leaves the theoretical result empty. Existing positions and pending entries retain their original policy, and local PAPER positions use their existing exit flow. Export the [pre-migration CSV](scripts/research/export_exit_cost_report.py) with `python3 scripts/research/export_exit_cost_report.py --login-path=quant-readonly --database=okx_quant > filtered-agents.csv`. The export uses a read-only transaction and the fallback fees. The in-app report uses available account fees to identify configured fallback stops that would widen.
- Use **Open Positions** to monitor exposure or close a position manually and **Open Orders / Protection** to check exchange orders and protective orders. Submission, fill, protection, and settlement have separate statuses. Historical details appear in **Trade Review**, **Lifecycle**, and **Close History**.
- After you manually close a fixed-contract agent’s position in **Open Positions**, the system checks the exchange fill and remaining position. Once the exchange confirms the position is flat, related orders have ended, and ownership checks pass, you can remove the Agent from the list. If its local trade still awaits settlement, the system archives the Agent and continues reconciliation. The engine also checks positions closed directly on OKX. It continues automatically only when its own confirmed exits account for the full position. External or unattributed exits pause the agent.
- **System Controls** offers an emergency stop. Pausing a fixed-symbol Agent or activating the emergency stop blocks new entries. While scheduling is enabled, the engine tracks submitted entries and manages protection and exposure reduction for existing positions.

## Settled profit and loss

The dashboard shows today’s and cumulative settled net P&L for the signed-in user. Select **Total P&L** to browse daily totals by month. Settlement dates use Beijing time (UTC+8). Fixed-symbol totals include settled exchange trades and exclude local paper trades. Scan-based trades enter the total once entry and exit fills, fees, and funding reconcile. The dashboard shows how many closed trades still await reconciliation.

## Observability

Use decision traces, application logs, and platform status to investigate blocked orders or market connectivity. The optional [Prometheus and Grafana Compose file](docker-compose.observability.yml) and [scrape configuration](observability/prometheus/prometheus.yml) run monitoring separately. The default scrape target is port 8080 on the host. Adjust it for the application's actual bind address and port. Before starting monitoring for the first time, set `GRAFANA_ADMIN_PASSWORD` and restrict access to the monitoring ports.

## Deployment and startup

### Command-line startup

Install JDK 17, Maven, Node.js 20, and npm, and have a MySQL database ready. Before the first run, set `MYSQL_HOST`, `MYSQL_PORT`, `MYSQL_DATABASE`, `MYSQL_USERNAME`, `MYSQL_PASSWORD`, `QUANT_AUTH_USERNAME`, `QUANT_AUTH_PASSWORD`, and `QUANT_CREDENTIAL_MASTER_KEY` in your shell environment. See [.env.example](.env.example) for the settings. Keep using the original credential encryption key with an existing database.

#### Linux / macOS

Run this command from the repository root. It builds the frontend, then uses `start.sh` to package and launch the application. Open `http://127.0.0.1:8080/` by default.

```bash
npm --prefix frontend ci && npm --prefix frontend run build && \
  TRADING_MODE=DISABLED QUANT_AGENT_AUTO_TRADE_ENABLED=false \
  SPRING_WEB_RESOURCES_STATIC_LOCATIONS=file:./frontend/dist/ ./start.sh
```

#### Windows

Install Python as well and open PowerShell at the repository root. The startup script uses your existing MySQL database and starts the frontend, backend, and market-data helper. Open `http://127.0.0.1:5173/`.

```powershell
$env:TRADING_MODE = 'DISABLED'
$env:QUANT_AGENT_AUTO_TRADE_ENABLED = 'false'
.\start-dev.cmd -SkipDocker
```

### Local Docker Compose startup

Install Docker Engine and Compose v2. From the repository root, create a local configuration file and generate a master key for credential encryption. The command preserves an existing `.env` file. If your database already contains encrypted credentials, keep using its original master key.

```bash
test -e .env || cp .env.example .env
openssl rand -base64 32
```

Edit `.env` in the repository root and replace the example values. Use `DISABLED` mode for the first run.

| Setting | Local value or purpose |
| --- | --- |
| `OKX_APP_IMAGE` | `okx-quant:local` |
| `TRADING_MODE` | `DISABLED` |
| `QUANT_AGENT_AUTO_TRADE_ENABLED` | `false` |
| `APP_BIND_ADDRESS` | `127.0.0.1` |
| `APP_PORT` | Defaults to `8080` |
| `MYSQL_PASSWORD`, `MYSQL_ROOT_PASSWORD` | Set separate passwords for the app and MySQL root accounts |
| `QUANT_AUTH_USERNAME`, `QUANT_AUTH_PASSWORD` | Set up the initial console administrator |
| `QUANT_CREDENTIAL_MASTER_KEY` | Enter the generated Base64 key and store it securely with the corresponding database backup |

```bash
docker build --target web-runtime -t okx-quant:local .
docker compose --env-file .env config --quiet
docker compose --env-file .env up -d --wait
docker compose --env-file .env ps
```

Open `http://127.0.0.1:8080/`, sign in as the initial administrator, and confirm that the system reports `DISABLED` as the trading mode. MySQL uses the named `mysql-data` volume, and Flyway runs migrations at application startup. If you changed `APP_PORT`, use that port in the URL. For LAN access, set `APP_BIND_ADDRESS` to the host's LAN address and check the firewall.

### Enable fixed-symbol Agents in Docker Compose

After preparing the local Compose configuration above, create `compose.single-symbol.yml` in the repository root with these settings.

```yaml
services:
  app:
    environment:
      QUANT_SINGLE_SYMBOL_ENABLED: "true"
      QUANT_REALTIME_WS_ENABLED: "true"
```

Start with both files. Keep `TRADING_MODE=DISABLED` in `.env` for a `PAPER` rehearsal. For OKX demo trading, change it to `DEMO`, run the same command to recreate the application container, and link an OKX demo account in the console.

```bash
docker compose --env-file .env -f docker-compose.yml -f compose.single-symbol.yml up -d --wait
```

### Server deployment and upgrades with Docker Compose

On the build machine, sign in to your container registry and run `./scripts/build-image.sh --push <image:tag>`. Copy `docker-compose.yml` and `deploy.sh` to the target server. Prepare a server-specific `.env` and set `OKX_APP_IMAGE` to the published image. Then check the configuration and deploy.

```bash
./deploy.sh --check
./deploy.sh
docker compose --env-file .env logs --tail=100 app
```

For upgrades, update the image tag and follow the same steps. Back up the database and retain its volume across deployments. `docker compose down -v` deletes the project's MySQL volume. Before rolling back the image, check whether the older application supports the current database schema.

### Trading modes

| Mode | Purpose |
| --- | --- |
| `DISABLED` | Monitor markets and review decisions with order placement and position closing disabled |
| `DEMO` | Use an OKX demo account to verify the trading workflow |
| `LIVE` | Trade with a real account. Deploying with `deploy.sh` requires `LIVE_DEPLOY_CONFIRM=I_UNDERSTAND_LIVE_TRADING` |

Store real passwords and credentials in the deployment environment or a secret manager.
