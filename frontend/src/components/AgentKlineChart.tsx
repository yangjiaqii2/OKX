import { Trigger as DialogTrigger } from '@radix-ui/react-dialog';
import { Maximize2 } from 'lucide-react';
import { useLayoutEffect, useMemo, useRef, useState, type PointerEvent } from 'react';
import { t, useLanguage } from '../i18n';
import { Dialog, DialogContent } from './ui/dialog';

type Candle = { ts: number; o: number; h: number; l: number; c: number; v: number };

export type AgentCandlePayload = {
  symbol: string;
  lastPrice?: number | null;
  changePct?: number | null;
  unrealizedPnl?: number | null;
  candles: Candle[];
};

type TradeLevels = {
  symbol: string;
  tpPrice?: number | null;
  tp2Price?: number | null;
  tp3Price?: number | null;
  slPrice?: number | null;
  confirmedStopPrice?: number | null;
};

type PriceLine = { label: string; price: number; color: string };
const up = '#16a34a';
const down = '#e11d48';

export function AgentKlineChart({ payload, symbol, entryPrice, trade }: {
  payload?: AgentCandlePayload;
  symbol: string;
  entryPrice?: number | null;
  trade?: TradeLevels;
}) {
  const [open, setOpen] = useState(false);
  const touchStart = useRef<{ x: number; y: number } | null>(null);
  const dragged = useRef(false);
  const name = payload?.symbol || symbol;
  const language = useLanguage();
  if (!payload?.candles.length) {
    return (
      <div className="flex h-[108px] items-center justify-between rounded-[16px] border border-line bg-canvas px-4 text-xs text-muted">
        <span>{name} · 1m · {payload ? t('暂无K线数据') : t('K线加载中')}</span>
        {payload?.lastPrice != null && <b>{payload.lastPrice.toLocaleString(language)}</b>}
      </div>
    );
  }

  const lines: PriceLine[] = [];
  function addLine(label: string, price: number | null | undefined, color: string) {
    if (price != null && Number.isFinite(price) && price > 0) lines.push({ label, price, color });
  }
  if (symbol === name) {
    addLine(t('入场价'), entryPrice, '#5388ce');
    if (trade?.symbol === name) {
      addLine(t('计划止盈') + ' 1', trade.tpPrice, up);
      addLine(t('计划止盈') + ' 2', trade.tp2Price, up);
      addLine(t('计划止盈') + ' 3', trade.tp3Price, up);
      addLine(trade.confirmedStopPrice != null ? t('已回读止损') : t('计划止损'), trade.confirmedStopPrice ?? trade.slPrice, down);
    }
  }
  const title = `${name} · 1m · ${t('K线图')}`;
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger asChild>
        <button type="button" aria-label={`${t('点击放大')} · ${title}`}
          className="block w-full cursor-pointer rounded-[16px] border border-line bg-canvas p-3 text-left hover:border-line-strong focus-visible:outline-accent"
          onPointerDownCapture={(event) => {
            dragged.current = false;
            touchStart.current = event.pointerType === 'touch' ? { x: event.clientX, y: event.clientY } : null;
          }}
          onPointerMoveCapture={(event) => {
            const start = touchStart.current;
            if (start && Math.hypot(event.clientX - start.x, event.clientY - start.y) > 5) dragged.current = true;
          }}
          onPointerUp={(event) => {
            if (event.pointerType === 'touch' && touchStart.current && !dragged.current) setOpen(true);
          }}
          onPointerCancel={() => { touchStart.current = null; }}
          onClick={(event) => {
            // Touch taps open on release; ignore the compatibility click after taps and swipes.
            if (event.detail > 0 && touchStart.current) event.preventDefault();
          }}
        >
          <span className="mb-2 flex flex-wrap items-center gap-x-2 text-[11px]">
            <strong className="text-ink">{name}</strong>
            <span className="text-muted">1m</span>
            {payload.lastPrice != null && <b className="font-mono text-ink">{payload.lastPrice.toLocaleString(language, { maximumSignificantDigits: 10 })}</b>}
            {payload.changePct != null &&
              <span title={t('图示区间涨跌幅')} className={payload.changePct >= 0 ? 'text-up' : 'text-down'}>
                {payload.changePct >= 0 ? '+' : ''}{payload.changePct.toFixed(2)}%
              </span>}
            <span className="ml-auto inline-flex items-center gap-1 text-muted"><Maximize2 size={12} />{t('点击放大')}</span>
          </span>
          <CandlePlot bars={payload.candles} lines={lines} />
        </button>
      </DialogTrigger>
      <DialogContent title={title} description={t('移动指针或左右滑动查看每根 K 线的数据。')} className="w-[min(1080px,calc(100vw-24px))] p-4 sm:p-6">
        <CandlePlot bars={payload.candles} lines={lines} expanded />
      </DialogContent>
    </Dialog>
  );
}

function CandlePlot({ bars, lines, expanded = false }: { bars: Candle[]; lines: PriceLine[]; expanded?: boolean }) {
  const language = useLanguage();
  const formats = useMemo(() => ({
    price: new Intl.NumberFormat(language, { maximumSignificantDigits: 10 }),
    time: new Intl.DateTimeFormat(language, { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }),
    dateTime: new Intl.DateTimeFormat(language, { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }),
  }), [language]);
  const svg = useRef<SVGSVGElement>(null);
  const [width, setWidth] = useState(expanded ? 900 : 420);
  useLayoutEffect(() => {
    const element = svg.current;
    if (!element) return;
    const resize = () => setWidth(Math.max(1, element.getBoundingClientRect().width));
    resize();
    const observer = new ResizeObserver(resize);
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  const [hover, setHover] = useState<number | null>(null);
  const index = Math.min(hover ?? bars.length - 1, bars.length - 1);
  const bar = bars[index];
  const change = bar.o > 0 ? (bar.c - bar.o) / bar.o * 100 : null;
  const max = Math.max(...bars.map(b => b.h), ...lines.map(line => line.price));
  const min = Math.min(...bars.map(b => b.l), ...lines.map(line => line.price));
  const padding = Math.max((max - min) * 0.06, Math.abs(max) * 0.00001, Number.EPSILON);
  const high = max + padding;
  const low = min - padding;
  const height = expanded ? 400 : 90;
  const priceTop = expanded ? 12 : 3;
  const priceBottom = expanded ? 288 : height - 3;
  const volumeTop = 306;
  const volumeBottom = 370;
  const ticks = useMemo(() => Array.from({ length: 5 }, (_, i) => high - (high - low) * i / 4), [high, low]);
  const axisWidth = useMemo(() => {
    if (!expanded) return 0;
    const prices = [...bars.map(b => b.c), ...ticks];
    return Math.max(56, ...prices.map(p => formats.price.format(p).length * 7 + 12));
  }, [bars, expanded, formats, ticks]);
  const left = expanded ? 5 : 0;
  const right = Math.max(left + 1, width - (expanded ? axisWidth : 0));
  const step = (right - left) / bars.length;
  const bodyWidth = Math.min(12, step * 0.68);
  const x = (i: number) => left + (i + 0.5) * step;
  const y = (p: number) => priceTop + (high - p) / (high - low) * (priceBottom - priceTop);
  const maxVolume = Math.max(...bars.map(b => b.v), Number.EPSILON);
  const timeCount = Math.min(bars.length, Math.max(2, Math.min(7, Math.floor((right - left) / 68))));
  function point(event: PointerEvent<SVGSVGElement>) {
    const bounds = event.currentTarget.getBoundingClientRect();
    if (!bounds.width) return;
    const px = (event.clientX - bounds.left) * width / bounds.width;
    setHover(Math.min(bars.length - 1, Math.max(0, Math.floor((px - left) / step))));
  }

  return (
    <span className="block">
      <span className={`mb-2 grid grid-cols-4 gap-x-2 gap-y-1 tabular-nums text-ink ${expanded ? 'sticky top-0 z-10 rounded-lg bg-canvas p-3 text-xs sm:grid-cols-8' : 'text-[10px]'}`}>
        <span className="col-span-2 whitespace-nowrap"><span className="text-muted">{t('时间')} </span>{formats.dateTime.format(bar.ts)}</span>
        <span className={bar.c >= bar.o ? 'text-up' : 'text-down'}>{change == null ? '—' : `${change >= 0 ? '+' : ''}${change.toFixed(2)}%`}</span>
        <span><span className="text-muted">Vol </span>{formats.price.format(bar.v)}</span>
        {(['o', 'h', 'l', 'c'] as const).map(key =>
          <span key={key}><span className="text-muted">{key.toUpperCase()} </span>{formats.price.format(bar[key])}</span>)}
      </span>
      <svg ref={svg} viewBox={`0 0 ${width} ${height}`} preserveAspectRatio="none" width="100%" height={height}
        className={`block touch-pan-y select-none [&>*]:pointer-events-none ${expanded ? 'cursor-crosshair' : ''}`}
        role="img" aria-label={expanded ? t('价格K线及成交量') : t('K线图')}
        onPointerDown={point} onPointerMove={point} onPointerLeave={() => setHover(null)} onPointerCancel={() => setHover(null)}>
        {expanded && ticks.map((price, i) => {
          return (
            <g key={i}>
              <line x1={left} x2={right} y1={y(price)} y2={y(price)} className="stroke-line" />
              <text x={right + 6} y={y(price)} dominantBaseline="middle" className="fill-muted text-[11px]">{formats.price.format(price)}</text>
            </g>
          );
        })}
        {hover != null && <rect x={x(index) - step / 2} y={0} width={step} height={expanded ? volumeBottom : height} fill="currentColor" opacity={0.09} />}
        {bars.map((b, i) => {
          const color = b.c >= b.o ? up : down;
          const volumeHeight = b.v / maxVolume * (volumeBottom - volumeTop);
          return (
            <g key={b.ts}>
              <line x1={x(i)} x2={x(i)} y1={y(b.h)} y2={y(b.l)} stroke={color} />
              <rect x={x(i) - bodyWidth / 2} y={y(Math.max(b.o, b.c))} width={bodyWidth}
                height={Math.max(1, Math.abs(y(b.o) - y(b.c)))} fill={color} />
              {expanded && <rect x={x(i) - bodyWidth / 2} y={volumeBottom - volumeHeight}
                width={bodyWidth} height={volumeHeight} fill={color} opacity={0.48} />}
            </g>
          );
        })}
        {lines.map(line => <line key={line.label} x1={left} x2={right} y1={y(line.price)} y2={y(line.price)} stroke={line.color} strokeDasharray="6 4" opacity={0.75} />)}
        {expanded && <>
          <line x1={left} x2={right} y1={volumeBottom} y2={volumeBottom} className="stroke-line" />
          <text x={right + 6} y={volumeTop + 10} className="fill-muted text-[11px]">Vol</text>
          {Array.from({ length: timeCount }, (_, n) => {
            const i = Math.round(n * (bars.length - 1) / Math.max(1, timeCount - 1));
            return <text key={i} x={x(i)} y={height - 8} textAnchor={n === 0 ? 'start' : n === timeCount - 1 ? 'end' : 'middle'}
              className="fill-muted text-[11px]">{formats.time.format(bars[i].ts)}</text>;
          })}
        </>}
        {hover != null && <g pointerEvents="none">
          <path d={`M ${x(index)} 0 V ${expanded ? volumeBottom : height} M ${left} ${y(bar.c)} H ${right}`}
            fill="none" className="stroke-muted" strokeDasharray="3 3" />
          <circle cx={x(index)} cy={y(bar.c)} r={3} className="fill-ink stroke-raised" />
          {expanded && <>
            <rect x={right} y={y(bar.c) - 9} width={width - right} height={18} rx={3} className="fill-ink" />
            <text x={right + 6} y={y(bar.c)} dominantBaseline="middle" className="fill-raised text-[11px]">{formats.price.format(bar.c)}</text>
          </>}
        </g>}
      </svg>
      {lines.length > 0 && <span className="mt-2 flex flex-wrap gap-x-3 gap-y-1 text-[10px] tabular-nums text-muted">
        {lines.map(line => <span key={line.label} className="inline-flex items-center gap-1">
          <span className="w-3 border-t border-dashed" style={{ borderColor: line.color }} />{line.label} {formats.price.format(line.price)}
        </span>)}
      </span>}
    </span>
  );
}
