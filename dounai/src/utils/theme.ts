import { computed, ref, type ComputedRef, type Ref } from 'vue';

/** 明暗主题：默认跟随系统；手动选择记在 localStorage，聊天页与操作台共用。 */
export type Theme = 'auto' | 'light' | 'dark';

const KEY = 'dounai.theme';

function readStored(): Theme {
  try {
    const raw = localStorage.getItem(KEY);
    return raw === 'light' || raw === 'dark' ? raw : 'auto';
  } catch {
    return 'auto';
  }
}

const theme = ref<Theme>(readStored());
const systemDark = ref(false);
let initialized = false;

function apply(themeValue: Theme): void {
  if (themeValue === 'auto') delete document.documentElement.dataset.theme;
  else document.documentElement.dataset.theme = themeValue;
}

function ensureInitialized(): void {
  if (initialized || typeof window === 'undefined') return;
  initialized = true;
  apply(theme.value);
  const media = window.matchMedia('(prefers-color-scheme: dark)');
  systemDark.value = media.matches;
  const onChange = (event: MediaQueryListEvent): void => {
    systemDark.value = event.matches;
  };
  if (typeof media.addEventListener === 'function') media.addEventListener('change', onChange);
  else media.addListener(onChange);
}

export const effectiveTheme: ComputedRef<'light' | 'dark'> = computed(() => {
  if (theme.value !== 'auto') return theme.value;
  return systemDark.value ? 'dark' : 'light';
});

export function nextTheme(current: Theme): Theme {
  if (current === 'auto') return 'light';
  if (current === 'light') return 'dark';
  return 'auto';
}

export function themeLabel(value: Theme): string {
  if (value === 'auto') return '跟随系统';
  return value === 'light' ? '浅色' : '深色';
}

export function setTheme(value: Theme): void {
  ensureInitialized();
  theme.value = value;
  try {
    localStorage.setItem(KEY, value);
  } catch {
    /* 隐私模式等场景下不可写，忽略 */
  }
  apply(value);
}

export function cycleTheme(): Theme {
  const next = nextTheme(theme.value);
  setTheme(next);
  return next;
}

export interface ThemeApi {
  theme: Ref<Theme>;
  effective: ComputedRef<'light' | 'dark'>;
  setTheme: (value: Theme) => void;
  cycleTheme: () => Theme;
  label: (value: Theme) => string;
}

export function useTheme(): ThemeApi {
  ensureInitialized();
  return {
    theme,
    effective: effectiveTheme,
    setTheme,
    cycleTheme,
    label: themeLabel,
  };
}
