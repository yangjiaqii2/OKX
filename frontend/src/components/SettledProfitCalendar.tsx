import { useState } from 'react';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import { getLanguage, t } from '../i18n';
import { cn } from '../lib/cn';
import { Button } from './ui/button';
import { Dialog, DialogContent } from './ui/dialog';

export type SettledProfit = {
  today: string;
  todayNetUsdt: number;
  totalNetUsdt: number;
  dailyNetUsdt: Record<string, number>;
  awaitingSettlement: number;
};

export function SettledProfitCalendar({ profit, formatAmount, onClose }: {
  profit: SettledProfit;
  formatAmount: (amount: number) => string;
  onClose: () => void;
}) {
  const [year, month] = profit.today.split('-').map(Number);
  const [monthStart, setMonthStart] = useState(() => new Date(Date.UTC(year, month - 1, 1)));
  const locale = getLanguage();
  const visibleYear = monthStart.getUTCFullYear();
  const visibleMonth = monthStart.getUTCMonth();
  const length = new Date(Date.UTC(visibleYear, visibleMonth + 1, 0)).getUTCDate();
  const offset = (monthStart.getUTCDay() + 6) % 7;
  const labelMonth = (date: Date) => date.toLocaleDateString(locale, { timeZone: 'UTC', year: 'numeric', month: 'long' });
  const navigate = (delta: number) => setMonthStart(new Date(Date.UTC(visibleYear, visibleMonth + delta, 1)));
  const isoMonth = monthStart.toISOString().slice(0, 7);
  return (
    <Dialog open onOpenChange={open => { if (!open) onClose(); }}>
      <DialogContent title={t('每日盈亏')} description={t('按北京时间统计系统已结算交易的净盈亏。')} className="w-[min(850px,calc(100vw-12px))] px-2 sm:px-5">
        <div className="mb-3 flex items-center gap-2">
          <Button size="icon" variant="quiet" aria-label={t('上个月')} onClick={() => navigate(-1)}><ChevronLeft size={17} /></Button>
          <span aria-live="polite" className="min-w-24 text-center text-sm font-semibold">{labelMonth(monthStart)}</span>
          <Button size="icon" variant="quiet" aria-label={t('下个月')} disabled={isoMonth >= profit.today.slice(0, 7)} onClick={() => navigate(1)}><ChevronRight size={17} /></Button>
          <Button className="ml-auto" onClick={() => setMonthStart(new Date(Date.UTC(year, month - 1, 1)))}>{t('本月')}</Button>
        </div>
        <div className="grid grid-cols-7 gap-px rounded-lg border border-line bg-sunken text-center">
          {Array.from({ length: 7 }, (_, i) => new Date(Date.UTC(2024, 0, 1 + i)).toLocaleDateString(locale, { timeZone: 'UTC', weekday: 'short' })).map(label =>
            <div key={label} className="py-2 text-xs font-medium text-muted">{label}</div>)}
          {Array.from({ length: offset }, (_, i) => <div key={'blank-' + i} aria-hidden />)}
          {Array.from({ length }, (_, i) => {
            const day = i + 1;
            const date = isoMonth + '-' + String(day).padStart(2, '0');
            const net = profit.dailyNetUsdt[date] ?? 0;
            return <div key={date} className={cn('min-w-0 bg-field px-0.5 py-2 sm:px-1', date === profit.today && 'ring-1 ring-inset ring-accent')}>
              <time dateTime={date} className="block text-xs font-medium">{day}</time>
              <span className={cn('mt-1 block break-words text-[10px] tabular-nums sm:text-xs', net > 0 ? 'text-up' : net < 0 ? 'text-down' : 'text-muted')}>{date <= profit.today ? formatAmount(net) : '—'}</span>
            </div>;
          })}
        </div>
      </DialogContent>
    </Dialog>
  );
}
