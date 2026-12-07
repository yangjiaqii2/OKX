import { positionDirection } from '../displayData';
import { PanelState } from './PanelState';
import { ScrollableTable } from './ScrollableTable';
import { TableBody, TableCell, TableHead, TableRow } from './ui/table';
import { ClosePositionButton } from './ClosePositionDialog';
import { formatLeverage, formatNumber, formatPrice, formatSide, formatStatus, formatUSDT, pnlColor } from '../formatters';
import { t, useLanguage } from '../i18n';

type PositionSnapshotTableProps = {
  positions: Record<string, unknown>[];
  closing?: boolean;
  closeDisabledReason?: string;
  onClosePosition?: (position: Record<string, unknown>) => void;
};

export function PositionSnapshotTable({ positions, closing = false, closeDisabledReason = '', onClosePosition }: PositionSnapshotTableProps) {
  useLanguage();
  if (positions.length === 0) {
    return <PanelState>{t('暂无持仓。若 OKX 实际有仓位，请查看接口错误信息和 API 读取权限。')}</PanelState>;
  }

  return (
    <>
      <div className="grid gap-3 md:hidden">
        {positions.map((position) => {
          const key = positionKey(position);
          const unmanaged = position.ownership === 'UNMANAGED';
          return (
            <details
              key={key}
              className={unmanaged
                ? 'rounded-[18px] border border-down/30 bg-down-soft p-3.5'
                : 'rounded-[18px] border border-line bg-raised p-3.5 shadow-[0_2px_10px_rgba(19,38,27,0.03)]'}
              open
            >
              <summary className="flex cursor-pointer list-none items-center justify-between gap-3">
                <div className="flex min-w-0 items-center gap-2">
                  <span className="truncate text-[14px] font-semibold text-ink">{String(position.instId ?? '-')}</span>
                  <span className="shrink-0 rounded-full bg-sunken px-2 py-0.5 text-[11px] font-medium text-muted">
                    {formatSide(positionDirection(position))} · {formatLeverage(position.leverage)}
                  </span>
                </div>
                <span className="shrink-0 text-[14px] font-semibold tabular-nums" style={{ color: pnlColor(position.unrealizedPnl) }}>
                  {formatUSDT(position.unrealizedPnl)}
                </span>
              </summary>
              <dl className="mt-3 grid grid-cols-2 gap-x-4 gap-y-2.5 rounded-[14px] bg-canvas p-3 text-[12px]">
                <Fact label={t('方向')} value={formatSide(positionDirection(position))} />
                <Fact label={t('模式')} value={`${formatSide(position.marginMode)} ${formatLeverage(position.leverage)}`} />
                <Fact label={t('数量')} value={formatNumber(position.size)} />
                <Fact label={t('均价')} value={formatPrice(position.avgPrice)} />
                <Fact label={t('真实保证金')} value={formatUSDT(position.margin)} />
                <Fact label={t('归属')} value={formatStatus(position.ownership)} />
              </dl>
              {onClosePosition ? (
                <div className="mt-3"><ClosePositionButton disabledReason={closeDisabledReason} loading={closing}
                  onClick={() => onClosePosition(position)} /></div>
              ) : null}
            </details>
          );
        })}
      </div>
      <div className="hidden md:block">
        <ScrollableTable label={t('持仓')}>
          <TableHead>
            <TableRow>
              <TableCell>{t('合约')}</TableCell>
              <TableCell>{t('方向')}</TableCell>
              <TableCell>{t('模式')}</TableCell>
              <TableCell align="right">{t('数量')}</TableCell>
              <TableCell align="right">{t('均价')}</TableCell>
              <TableCell align="right">{t('真实保证金')}</TableCell>
              <TableCell align="right">{t('未实现盈亏')}</TableCell>
              <TableCell>{t('状态')}</TableCell>
              <TableCell>{t('归属')}</TableCell>
              {onClosePosition ? <TableCell align="right">{t('操作')}</TableCell> : null}
            </TableRow>
          </TableHead>
          <TableBody>
            {positions.map((position) => {
              const key = positionKey(position);
              return (
                <TableRow key={key}>
                  <TableCell className="font-semibold">{String(position.instId ?? '-')}</TableCell>
                  <TableCell>{formatSide(positionDirection(position))}</TableCell>
                  <TableCell>{`${formatSide(position.marginMode)} ${formatLeverage(position.leverage)}`}</TableCell>
                  <TableCell align="right">{formatNumber(position.size)}</TableCell>
                  <TableCell align="right">{formatPrice(position.avgPrice)}</TableCell>
                  <TableCell align="right">{formatUSDT(position.margin)}</TableCell>
                  <TableCell align="right" style={{ color: pnlColor(position.unrealizedPnl) }} className="font-medium">{formatUSDT(position.unrealizedPnl)}</TableCell>
                  <TableCell>{formatStatus(position.mode)}</TableCell>
                  <TableCell className={position.ownership === 'UNMANAGED' ? 'font-medium text-down' : 'text-muted'}>
                    <span title={String(position.reconciliationReason ?? 'OWNERSHIP_UNKNOWN')}>{formatStatus(position.ownership)}</span>
                  </TableCell>
                  {onClosePosition ? (
                    <TableCell align="right">
                      <ClosePositionButton disabledReason={closeDisabledReason} loading={closing}
                        onClick={() => onClosePosition(position)} />
                    </TableCell>
                  ) : null}
                </TableRow>
              );
            })}
          </TableBody>
        </ScrollableTable>
      </div>
    </>
  );
}

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <div>
      <dt className="text-[12px] text-muted">{label}</dt>
      <dd className="font-medium tabular-nums">{value}</dd>
    </div>
  );
}

export function positionKey(position: Record<string, unknown>) {
  return `${String(position.instId ?? '-')}-${String(position.posSide ?? 'net')}-${String(position.marginMode ?? '')}`;
}
