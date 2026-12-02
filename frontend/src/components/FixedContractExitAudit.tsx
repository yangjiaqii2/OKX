import { t } from '../i18n';
import { formatNumber } from '../formatters';

type Execution = {
  level: string; type?: string; orderId?: string; state?: string; attempt: number;
  targetPrice?: number; referencePrice?: number; requestedPrice?: number; filled: number; averageFillPrice?: number;
  adverseSlippagePct?: number; signedFeeUsdt?: number; netPnlUsdt?: number; fallbackReason?: string;
};
type Fill = {
  level: string; orderId: string; exchangeTradeId: string; price: number; size: number; signedFee?: number;
  feeCurrency?: string; executedAt: string; referencePrice?: number; triggerPrice?: number; adverseSlippagePct?: number;
};
export type FixedTradeAudit = {
  exitPolicyJson?: string | null; actualEntryFeeUsdt?: number | null; entryAdverseSlippagePct?: number;
  theoreticalNetUsdt?: number | null; realizedPnlUsdt?: number | null; fundingFeeUsdt?: number | null;
  initialRisk?: number; initialNotionalUsdt?: number; initialStopPrice?: number; confirmedStopSize?: number;
  exitExecutions?: Execution[]; executionFills?: Fill[]; executionFillAuditComplete?: boolean | null;
};

export function FixedContractExitAudit({ trade }: { trade: FixedTradeAudit }) {
  if (!trade.exitPolicyJson) return null;
  const difference = trade.theoreticalNetUsdt != null && trade.realizedPnlUsdt != null
    ? trade.realizedPnlUsdt - trade.theoreticalNetUsdt : null;
  return <details className="mt-3 border-t border-line pt-2">
    <summary className="cursor-pointer font-medium">{t('分档成交与成本')}</summary>
    <dl className="my-2 grid grid-cols-2 gap-2 sm:grid-cols-4">
      {[
        [t('初始止损'), trade.initialStopPrice], ['1R', trade.initialRisk],
        [t('初始名义仓位 (USDT)'), trade.initialNotionalUsdt], [t('已确认止损张数'), trade.confirmedStopSize],
        [t('开仓不利滑点 (%)'), trade.entryAdverseSlippagePct], [t('实际开仓费用 (USDT)'), trade.actualEntryFeeUsdt],
        [t('理论净盈亏 (USDT)'), trade.theoreticalNetUsdt], [t('实际减理论 (USDT)'), difference],
        [t('资金费 (USDT)'), trade.fundingFeeUsdt],
      ].map(([label, value]) => <div key={String(label)}><dt className="text-muted">{label}</dt><dd>{formatNumber(value, 8)}</dd></div>)}
    </dl>
    {trade.executionFillAuditComplete !== true && <p className="my-2 text-muted">{t('逐笔成交待核对')}</p>}
    {trade.exitExecutions?.map((leg) => <div className="mt-2 rounded-md bg-raised p-2" key={leg.level + '-' + leg.type + '-' + leg.orderId + '-' + leg.attempt}>
      <b>{leg.level} · {leg.type} · {leg.state ?? '—'}</b>
      <div>{t('目标及成交均价')} {formatNumber(leg.targetPrice, 8)} / {formatNumber(leg.averageFillPrice, 8)}
        {' · '}{t('已成交')} {formatNumber(leg.filled, 8)}{' · '}{t('不利滑点 (%)')} {formatNumber(leg.adverseSlippagePct, 6)}</div>
      <div>{t('手续费及返佣 (USDT)')} {formatNumber(leg.signedFeeUsdt, 8)}{' · '}{t('该档净盈亏 (USDT)')} {formatNumber(leg.netPnlUsdt, 8)}</div>
      {leg.fallbackReason && <div>{leg.fallbackReason}</div>}
    </div>)}
    {Boolean(trade.executionFills?.length) && <details className="mt-2">
      <summary className="cursor-pointer">{t('逐笔成交')} ({trade.executionFills?.length})</summary>
      {trade.executionFills?.map(f => <p className="mt-1 break-words" key={f.orderId + '-' + f.exchangeTradeId}>
        {new Date(f.executedAt).toLocaleString()} · {f.level} · #{f.exchangeTradeId} · {formatNumber(f.size, 8)} @ {formatNumber(f.price, 8)}
        {f.triggerPrice != null && <> · {t('触发价')} {formatNumber(f.triggerPrice, 8)}</>}
        {' · '}{t('手续费')} {formatNumber(f.signedFee, 8)} {f.feeCurrency} · {t('不利滑点 (%)')} {formatNumber(f.adverseSlippagePct, 6)}
      </p>)}
    </details>}
  </details>;
}
