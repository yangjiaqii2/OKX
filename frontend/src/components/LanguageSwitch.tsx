import { setLanguage, useLanguage } from '../i18n';

export function LanguageSwitch({ className = '' }: { className?: string }) {
  const language = useLanguage();
  const english = language === 'en-US';
  const target = english ? 'zh-CN' : 'en-US';
  const label = english ? 'Switch to Simplified Chinese' : '切换到英文';
  return (
    <button
      type="button"
      className={`inline-flex h-8 items-center justify-center rounded-lg px-2 text-[12px] font-medium leading-none text-muted transition-colors hover:bg-sunken hover:text-ink sm:px-2.5 sm:text-[13px] sm:text-ink ${className}`}
      aria-label={label}
      title={label}
      onClick={() => setLanguage(target)}
    >
      <span lang={target} className="sm:hidden">{english ? '中' : 'EN'}</span>
      <span lang={target} className="hidden sm:inline">{english ? '简体中文' : 'English'}</span>
    </button>
  );
}
