export interface CircleSpec {
  cx: number | string;
  cy: number | string;
  r: number | string;
  fill?: string;
}

export interface RectSpec {
  x: number;
  y: number;
  width: number;
  height: number;
  rx?: number;
}

export interface IconSpec {
  paths?: string[];
  circles?: CircleSpec[];
  rects?: RectSpec[];
}

export type IconName =
  | 'plus'
  | 'history'
  | 'menu'
  | 'search'
  | 'sun'
  | 'moon'
  | 'auto'
  | 'paperclip'
  | 'globe'
  | 'send'
  | 'stop'
  | 'copy'
  | 'refresh'
  | 'trash'
  | 'ban'
  | 'settings'
  | 'list'
  | 'activity'
  | 'chart'
  | 'home'
  | 'logout'
  | 'power'
  | 'close'
  | 'check'
  | 'chevron-down'
  | 'chevron-right'
  | 'arrow-down'
  | 'arrow-left'
  | 'more'
  | 'filter'
  | 'external'
  | 'key'
  | 'lock'
  | 'image'
  | 'edit'
  | 'eye'
  | 'alert';

export const ICONS: Record<IconName, IconSpec> = {
  plus: { paths: ['M12 5v14M5 12h14'] },
  history: { paths: ['M3 12a9 9 0 1 0 3-6.7', 'M3 4v5h5', 'M12 8v4l3 2'] },
  menu: { paths: ['M4 7h16M4 12h16M4 17h16'] },
  search: { circles: [{ cx: 11, cy: 11, r: 7 }], paths: ['M20 20l-3.5-3.5'] },
  sun: {
    circles: [{ cx: 12, cy: 12, r: 4 }],
    paths: [
      'M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41',
    ],
  },
  moon: { paths: ['M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z'] },
  auto: { circles: [{ cx: 12, cy: 12, r: 9 }], paths: ['M12 3v18'] },
  paperclip: {
    paths: [
      'M21.44 11.05l-9.19 9.19a6 6 0 0 1-8.49-8.49l9.19-9.19a4 4 0 0 1 5.66 5.66l-9.2 9.19a2 2 0 0 1-2.83-2.83l8.49-8.48',
    ],
  },
  globe: {
    circles: [{ cx: 12, cy: 12, r: 10 }],
    paths: [
      'M2 12h20',
      'M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z',
    ],
  },
  send: { paths: ['M12 19V5M5 12l7-7 7 7'] },
  stop: { rects: [{ x: 7, y: 7, width: 10, height: 10, rx: 2 }] },
  copy: {
    rects: [{ x: 9, y: 9, width: 13, height: 13, rx: 2 }],
    paths: ['M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1'],
  },
  refresh: {
    paths: [
      'M23 4v6h-6M1 20v-6h6',
      'M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15',
    ],
  },
  trash: {
    paths: ['M3 6h18M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2m3 0v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6h14z'],
  },
  ban: { circles: [{ cx: 12, cy: 12, r: 10 }], paths: ['M4.93 4.93l14.14 14.14'] },
  settings: {
    paths: ['M4 6h16M4 12h16M4 18h16'],
    circles: [
      { cx: 9, cy: 6, r: 2 },
      { cx: 15, cy: 12, r: 2 },
      { cx: 7, cy: 18, r: 2 },
    ],
  },
  list: { paths: ['M8 6h13M8 12h13M8 18h13', 'M3 6h.01M3 12h.01M3 18h.01'] },
  activity: { paths: ['M22 12h-4l-3 9L9 3l-3 9H2'] },
  chart: { paths: ['M3 3v18h18', 'M7 15v3M12 10v8M17 6v12'] },
  home: { paths: ['M3 10.5L12 3l9 7.5V21a1 1 0 0 1-1 1h-5v-7H9v7H4a1 1 0 0 1-1-1z'] },
  logout: { paths: ['M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4', 'M16 17l5-5-5-5M21 12H9'] },
  power: { paths: ['M18.36 6.64a9 9 0 1 1-12.73 0', 'M12 2v10'] },
  close: { paths: ['M6 6l12 12M18 6L6 18'] },
  check: { paths: ['M20 6L9 17l-5-5'] },
  'chevron-down': { paths: ['M6 9l6 6 6-6'] },
  'chevron-right': { paths: ['M9 6l6 6-6 6'] },
  'arrow-down': { paths: ['M12 5v14M5 12l7 7 7-7'] },
  'arrow-left': { paths: ['M19 12H5M12 19l-7-7 7-7'] },
  more: {
    circles: [
      { cx: 5, cy: 12, r: 1.5 },
      { cx: 12, cy: 12, r: 1.5 },
      { cx: 19, cy: 12, r: 1.5 },
    ],
  },
  filter: { paths: ['M4 5h16l-6 7v6l-4 2v-8z'] },
  external: {
    paths: ['M14 3h7v7M21 3l-9 9', 'M10 5H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-5'],
  },
  key: {
    circles: [{ cx: 7.5, cy: 15.5, r: 4.5 }],
    paths: ['M10.5 12.5L21 2M16 7l3 3'],
  },
  lock: {
    rects: [{ x: 3, y: 11, width: 18, height: 11, rx: 2 }],
    paths: ['M7 11V7a5 5 0 0 1 10 0v4'],
  },
  image: {
    rects: [{ x: 3, y: 3, width: 18, height: 18, rx: 2 }],
    circles: [{ cx: 8.5, cy: 8.5, r: 1.5 }],
    paths: ['M21 15l-5-5L5 21'],
  },
  edit: { paths: ['M12 20h9', 'M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z'] },
  eye: {
    paths: ['M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z'],
    circles: [{ cx: 12, cy: 12, r: 3 }],
  },
  alert: { circles: [{ cx: 12, cy: 12, r: 10 }], paths: ['M12 9v4M12 17h.01'] },
};
