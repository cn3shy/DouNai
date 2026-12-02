/** 明暗主题：默认跟随系统，手动切换记在 localStorage。 */
export type Theme = 'auto' | 'light' | 'dark';

const KEY = 'dounai.theme';

export function storedTheme(): Theme {
  const raw = localStorage.getItem(KEY);
  return raw === 'light' || raw === 'dark' ? raw : 'auto';
}

export function applyTheme(theme: Theme): void {
  localStorage.setItem(KEY, theme);
  if (theme === 'auto') {
    delete document.documentElement.dataset.theme;
  } else {
    document.documentElement.dataset.theme = theme;
  }
}

/** 当前视觉上生效的主题（auto 时按系统）。 */
export function effectiveTheme(theme: Theme): 'light' | 'dark' {
  if (theme !== 'auto') return theme;
  return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

export function toggleTheme(theme: Theme): Theme {
  const next = effectiveTheme(theme) === 'dark' ? 'light' : 'dark';
  applyTheme(next);
  return next;
}

/** 启动时把存储的选择落到 <html data-theme>。 */
export function initTheme(): Theme {
  const theme = storedTheme();
  applyTheme(theme);
  return theme;
}
