import { useEffect, useState } from 'react';
import { useNotify } from 'react-admin';
import { quantApi } from '../api/quantApi';
import { PageHeader, PageShell } from '../components/PageShell';
import { PanelState } from '../components/PanelState';
import { ScrollableTable } from '../components/ScrollableTable';
import { Alert } from '../components/ui/alert';
import { TableBody, TableCell, TableHead, TableRow } from '../components/ui/table';
import { formatPrice, formatUSDT } from '../formatters';
import { cn } from '../lib/cn';
import { t, useLanguage } from '../i18n';

type ClosedAgentTrade = {
  id: number;
  agentId: number;
  agentName: string;
  symbol: string;
  direction: string;
  marginUsdt: number;
  leverage: number;
  contractSize: number;
  entryPrice: number;
  exitPrice?: number | null;
  tpPrice?: number | null;
  slPrice?: number | null;
  realizedPnlUsdt?: number | null;
  feeUsdt?: number | null;
  openedAt: string;
  closedAt?: string | null;
};

export function ClosePositionRecordList() {
  useLanguage();
  const notify = useNotify();
  const [items, setItems] = useState<ClosedAgentTrade[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  async function load() {
    setLoading(true);
    setError('');
    try {
      const data = (await quantApi.allAgentTrades({ limit: 100, status: 'CLOSED' })) as ClosedAgentTrade[];
      setItems(Array.isArray(data) ? data : []);
    } catch (loadError) {
      const message = loadError instanceof Error ? loadError.message : t('平仓记录加载失败');
      setError(message);
      notify(message, { type: 'error' });
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void load();
  }, []);

  return (
    <PageShell title={t('平仓记录')}>
      <PageHeader
        title={t('平仓记录')}
        subtitle={`${t('展示单币实时 Agent 的每一次平仓结算记录')} · ${t('共 ')}${items.length}${t(' 条')}`}
        onRefresh={() => void load()}
        refreshing={loading}
      />
      <div className="mt-4 space-y-3">
        {error ? <Alert severity="error">{error}</Alert> : null}
        {loading && items.length === 0 ? (
          <PanelState loading />
        ) : items.length === 0 ? (
          <PanelState>{t('暂无 Agent 平仓记录。')}</PanelState>
        ) : (
          <ScrollableTable label={t('平仓记录')}>
            <TableHead>
              <TableRow>
                <TableCell>{t('所属 Agent')}</TableCell>
                <TableCell>{t('合约')}</TableCell>
                <TableCell>{t('方向')}</TableCell>
                <TableCell>{t('保证金 / 杠杆')}</TableCell>
                <TableCell>{t('张数')}</TableCell>
                <TableCell>{t('入场价')}</TableCell>
                <TableCell>{t('平仓价')}</TableCell>
                <TableCell>{t('手续费')}</TableCell>
                <TableCell>{t('已实现盈亏')}</TableCell>
                <TableCell>{t('平仓时间')}</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {items.map((row) => {
                const pnl = row.realizedPnlUsdt == null ? 0 : Number(row.realizedPnlUsdt);
                return (
                  <TableRow key={row.id}>
                    <TableCell className="font-semibold text-ink">{row.agentName}</TableCell>
                    <TableCell className="font-medium text-ink">{row.symbol}</TableCell>
                    <TableCell>
                      <span
                        className={cn(
                          'rounded-full px-2 py-0.5 text-[11px] font-semibold',
                          row.direction === 'LONG' ? 'bg-emerald-500/15 text-up' : 'bg-rose-500/15 text-down',
                        )}
                      >
                        {row.direction}
                      </span>
                    </TableCell>
                    <TableCell>{row.marginUsdt} U · {row.leverage}x</TableCell>
                    <TableCell>{row.contractSize}</TableCell>
                    <TableCell>{formatPrice(row.entryPrice)}</TableCell>
                    <TableCell>{row.exitPrice != null ? formatPrice(row.exitPrice) : '-'}</TableCell>
                    <TableCell>{Number(row.feeUsdt ?? 0).toFixed(2)} U</TableCell>
                    <TableCell className={cn('font-semibold', pnl >= 0 ? 'text-up' : 'text-down')}>
                      {row.realizedPnlUsdt == null ? '-' : `${pnl >= 0 ? '+' : ''}${formatUSDT(pnl)}`}
                    </TableCell>
                    <TableCell className="text-muted">
                      {row.closedAt ? new Date(row.closedAt).toLocaleString() : new Date(row.openedAt).toLocaleString()}
                    </TableCell>
                  </TableRow>
                );
              })}
            </TableBody>
          </ScrollableTable>
        )}
      </div>
    </PageShell>
  );
}
