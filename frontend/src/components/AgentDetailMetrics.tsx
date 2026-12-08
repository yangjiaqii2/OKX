import type { ReactNode } from 'react';
import { t } from '../i18n';

export function directionLabel(side?: string | null) {
  switch (side?.toUpperCase()) {
    case 'LONG': return t('看涨做多');
    case 'SHORT': return t('看跌做空');
    case 'NEUTRAL': return t('中性观望');
    default: return side || '—';
  }
}

export function DetailMetric({ label, value, note, tone }: {
  label: string; value: ReactNode; note?: ReactNode; tone?: string;
}) {
  return <div className="min-w-0 bg-canvas p-3 sm:p-4">
    <dt className="text-xs font-medium text-muted">{label}</dt>
    <dd className={`mt-1 break-words text-xl font-semibold tabular-nums sm:text-2xl ${tone || 'text-ink'}`}>{value}</dd>
    {note && <dd className="mt-1 text-xs leading-5 text-muted">{note}</dd>}
  </div>;
}
