// Tiny DOM/UI toolkit shared by all pages: element builder, icons, toasts,
// confirm modal, formatting helpers. No framework, no dependencies.

export type ElAttrs = Record<string, unknown>;

export function el<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  attrs: ElAttrs = {},
  children: Array<Node | string> = [],
): HTMLElementTagNameMap[K] {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value === null || value === undefined || value === false) continue;
    if (key === 'class') node.className = String(value);
    else if (key === 'text') node.textContent = String(value);
    else if (key === 'html') node.innerHTML = String(value);
    else if (key.startsWith('on') && typeof value === 'function') {
      node.addEventListener(key.slice(2).toLowerCase(), value as EventListener);
    } else if (key === 'style' && typeof value === 'object') {
      Object.assign(node.style, value as CSSStyleDeclaration);
    } else if (key === 'dataset' && typeof value === 'object') {
      Object.assign(node.dataset, value as DOMStringMap);
    } else if (value === true) {
      node.setAttribute(key, '');
    } else if (key === 'checked') {
      (node as HTMLInputElement).checked = Boolean(value);
    } else if (key === 'value') {
      (node as HTMLInputElement).value = String(value);
    } else {
      node.setAttribute(key, String(value));
    }
  }
  for (const child of children) {
    node.appendChild(typeof child === 'string' ? document.createTextNode(child) : child);
  }
  return node;
}

export function svgIcon(paths: string, size = 20): HTMLElement {
  return el('span', {
    class: 'icon', html:
      `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${paths}</svg>`,
  });
}

// Stroke icons (24x24 grid), hand-authored geometric paths.
const P = {
  home: '<path d="M3 9.5 12 3l9 6.5V21h-6v-6h-6v6H3z"/>',
  upload: '<path d="M12 16V4m0 0 4 4m-4-4L8 8"/><path d="M4 16v3a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-3"/>',
  download: '<path d="M12 4v12m0 0 4-4m-4 4-4-4"/><path d="M4 16v3a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-3"/>',
  queue: '<path d="M4 6h16M4 12h16M4 18h10"/><path d="M17 18l3 3m0-3-3 3"/>',
  grid: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
  archive: '<rect x="3" y="4" width="18" height="5" rx="1"/><path d="M5 9v11h14V9"/><path d="M10 13h4"/>',
  shield: '<path d="M12 3l7 3v5c0 5-3.5 8-7 10-3.5-2-7-5-7-10V6z"/><path d="M9 12l2 2 4-4"/>',
  wrench: '<path d="M14.7 6.3a4.5 4.5 0 0 0-6 6L3 18l3 3 5.7-5.7a4.5 4.5 0 0 0 6-6L14 13l-3-3 3.7-3.7z"/>',
  cpu: '<rect x="7" y="7" width="10" height="10" rx="2"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M19 5l-2 2M7 17l-2 2"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 3"/>',
  gear: '<circle cx="12" cy="12" r="3.2"/><path d="M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3M5 5l2.1 2.1M16.9 16.9 19 19M19 5l-2.1 2.1M7.1 16.9 5 19"/>',
  search: '<circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/>',
  x: '<path d="M5 5l14 14M19 5 5 19"/>',
  check: '<path d="M4 12.5 9.5 18 20 6.5"/>',
  trash: '<path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"/>',
  folder: '<path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/>',
  refresh: '<path d="M20 12a8 8 0 1 1-2.34-5.66M20 4v5h-5"/>',
  play: '<path d="M6 4l14 8-14 8z"/>',
  chevD: '<path d="M6 9l6 6 6-6"/>', chevU: '<path d="M6 15l6-6 6 6"/>',
  up: '<path d="M12 19V5m0 0-6 6m6-6 6 6"/>', down: '<path d="M12 5v14m0 0 6-6m-6 6-6-6"/>',
  file: '<path d="M6 2h8l5 5v15H6z"/><path d="M14 2v5h5"/>',
  box: '<path d="M21 8 12 3 3 8v8l9 5 9-5z"/><path d="M3 8l9 5 9-5M12 13v8"/>',
  db: '<ellipse cx="12" cy="5" rx="8" ry="3"/><path d="M4 5v14c0 1.7 3.6 3 8 3s8-1.3 8-3V5"/><path d="M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3"/>',
  activity: '<path d="M3 12h4l3 8 4-16 3 8h4"/>',
  zap: '<path d="M13 2 4 14h6l-1 8 9-12h-6z"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v6M12 8h.01"/>',
  alert: '<path d="M10.3 3.8 2.6 17a2 2 0 0 0 1.7 3h15.4a2 2 0 0 0 1.7-3L13.7 3.8a2 2 0 0 0-3.4 0z"/><path d="M12 9v4M12 17h.01"/>',
  lock: '<rect x="5" y="11" width="14" height="9" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/>',
  key: '<circle cx="8" cy="15" r="4.5"/><path d="M11.2 11.8 20 3m-3 1 3 3m-6 0 3 3"/>',
  drive: '<rect x="3" y="7" width="18" height="10" rx="2"/><path d="M7 15.5h.01M17 15.5h.01M7 10.5h6"/>',
  copy: '<rect x="9" y="9" width="12" height="12" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/>',
  share: '<circle cx="6" cy="12" r="2.5"/><circle cx="18" cy="6" r="2.5"/><circle cx="18" cy="18" r="2.5"/><path d="M8.2 10.8 15.8 7.2M8.2 13.2l7.6 3.6"/>',
  flask: '<path d="M10 2h4M11 2v6l-4.5 8.2A2.4 2.4 0 0 0 8.6 20h6.8a2.4 2.4 0 0 0 2.1-3.8L13 8V2"/><path d="M8 15h8"/>',
  eye: '<path d="M2 12s3.5-6 10-6 10 6 10 6-3.5 6-10 6-10-6-10-6z"/><circle cx="12" cy="12" r="3"/>',
  scale: '<path d="M12 3v18M5 21h14M12 6H5m7 0h7"/><path d="M5 6l-2.5 6a3.5 3.5 0 0 0 5 0L5 6zM19 6l-2.5 6a3.5 3.5 0 0 0 5 0L19 6z"/>',
  rotate: '<path d="M3 12a9 9 0 1 0 3-6.7L3 8"/><path d="M3 3v5h5"/>',
  ban: '<circle cx="12" cy="12" r="9"/><path d="M5.5 5.5l13 13"/>',
  smartphone: '<rect x="7" y="2" width="10" height="20" rx="2"/><path d="M12 18h.01"/>',
  moon: '<path d="M21 12.8A9 9 0 1 1 11.2 3 7 7 0 0 0 21 12.8z"/>',
  sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/>',
  gauge: '<path d="M4 14a8 8 0 1 1 16 0"/><path d="M12 14l4-4"/><path d="M3 18h18"/>',
  listPlus: '<path d="M8 6h13M8 12h13M8 18h13"/><path d="M3 6h.01M3 12h.01M3 18h.01"/>',
  verified: '<path d="M12 2l2.4 2 3.1-.3 1 3 3 1-1.2 2.9L22 13l-1.7 2.4L21.5 18l-3 1.1-1 3-3.1-.3L12 24l-2.4-2.2-3.1.3-1-3-3-1.1 1.2-2.6L2 13l1.7-2.4L2.5 8l3-1 1-3 3.1.3z"/><path d="M9 12.2l2 2 4-4.4"/>',
  layers: '<path d="M12 3 3 8l9 5 9-5z"/><path d="M3 13l9 5 9-5"/>',
  history: '<path d="M3 12a9 9 0 1 0 3-6.7L3 8"/><path d="M3 3v5h5"/><path d="M12 8v4l3 3"/>',
  settings2: '<path d="M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z"/><path d="M19.4 15a1.7 1.7 0 0 0 .34 1.87l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06A1.7 1.7 0 0 0 15 19.4a1.7 1.7 0 0 0-1 1.55V21a2 2 0 1 1-4 0v-.09A1.7 1.7 0 0 0 9 19.4a1.7 1.7 0 0 0-1.87.34l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06A1.7 1.7 0 0 0 4.6 15a1.7 1.7 0 0 0-1.55-1H3a2 2 0 1 1 0-4h.09A1.7 1.7 0 0 0 4.6 9a1.7 1.7 0 0 0-.34-1.87l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06A1.7 1.7 0 0 0 9 4.6a1.7 1.7 0 0 0 1-1.55V3a2 2 0 1 1 4 0v.09c0 .68.4 1.3 1 1.55.6.26 1.3.13 1.87-.34l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06A1.7 1.7 0 0 0 19.4 9c.24.6.86 1 1.51 1H21a2 2 0 1 1 0 4h-.09c-.65 0-1.27.4-1.51 1z"/>',
} as const;

export type IconName = keyof typeof P;

export function icon(name: IconName, size = 20): HTMLElement {
  return svgIcon(P[name], size);
}

// ---------------------------------------------------------------------------
// Toasts
// ---------------------------------------------------------------------------

let toastRoot: HTMLElement | null = null;

export function toast(message: string, kind: 'ok' | 'err' | 'info' = 'ok') {
  if (!toastRoot) {
    toastRoot = el('div', { id: 'toasts', 'aria-live': 'polite' });
    document.body.appendChild(toastRoot);
  }
  const t = el('div', { class: `toast toast-${kind}` }, [
    icon(kind === 'err' ? 'alert' : kind === 'info' ? 'info' : 'check', 17),
    el('span', { text: message }),
  ]);
  toastRoot.appendChild(t);
  requestAnimationFrame(() => t.classList.add('show'));
  setTimeout(() => {
    t.classList.remove('show');
    setTimeout(() => t.remove(), 320);
  }, 3400);
}

// ---------------------------------------------------------------------------
// Modal / confirm
// ---------------------------------------------------------------------------

export interface ConfirmOptions {
  title: string;
  body: string;
  confirmText?: string;
  cancelText?: string;
  danger?: boolean;
}

export function confirmDialog(opts: ConfirmOptions): Promise<boolean> {
  return new Promise((resolve) => {
    const overlay = el('div', { class: 'modal-overlay' });
    let settled = false;
    const close = (v: boolean) => {
      if (settled) return;
      settled = true;
      overlay.remove();
      resolve(v);
    };
    const sheet = el('div', { class: 'modal-sheet', role: 'dialog', 'aria-modal': 'true' }, [
      el('div', { class: 'modal-title' }, [
        icon(opts.danger ? 'alert' : 'info', 20),
        el('span', { text: opts.title }),
      ]),
      el('p', { class: 'modal-body', text: opts.body }),
      el('div', { class: 'modal-actions' }, [
        el('button', { class: 'btn btn-ghost', text: opts.cancelText ?? 'Cancel', onclick: () => close(false) }),
        el('button', { class: opts.danger ? 'btn btn-danger' : 'btn btn-primary', text: opts.confirmText ?? 'OK', onclick: () => close(true) }),
      ]),
    ]);
    overlay.appendChild(sheet);
    overlay.addEventListener('pointerdown', (e) => { if (e.target === overlay) close(false); });
    document.body.appendChild(overlay);
    requestAnimationFrame(() => overlay.classList.add('show'));
  });
}

/**
 * Opens a bottom-sheet modal with caller-provided body content.
 * Returns a close() function.
 */
export function openModal(title: string, body: Node, opts: { wide?: boolean } = {}): () => void {
  const overlay = el('div', { class: 'modal-overlay' });
  const closeBtn = el('button', { class: 'icon-btn', 'aria-label': 'Close', onclick: () => close() }, [icon('x', 19)]);
  const sheet = el('div', { class: 'modal-sheet' + (opts.wide ? ' modal-wide' : ''), role: 'dialog', 'aria-modal': 'true' }, [
    el('div', { class: 'modal-head' }, [el('div', { class: 'modal-title', text: title }), closeBtn]),
    el('div', { class: 'modal-content' }, [body]),
  ]);
  let closed = false;
  function close() {
    if (closed) return;
    closed = true;
    overlay.classList.remove('show');
    setTimeout(() => overlay.remove(), 220);
  }
  overlay.appendChild(sheet);
  overlay.addEventListener('pointerdown', (e) => { if (e.target === overlay) close(); });
  document.body.appendChild(overlay);
  requestAnimationFrame(() => overlay.classList.add('show'));
  return close;
}

// ---------------------------------------------------------------------------
// Formatting
// ---------------------------------------------------------------------------

export function formatBytes(bytes: number | null | undefined): string {
  if (bytes === null || bytes === undefined || !Number.isFinite(bytes) || bytes < 0) return '—';
  if (bytes < 1024) return `${bytes} B`;
  const units = ['KB', 'MB', 'GB', 'TB'];
  let v = bytes / 1024;
  let u = units[0];
  for (let i = 0; i < units.length; i++) {
    u = units[i]!;
    if (v < 1024 || i === units.length - 1) break;
    v /= 1024;
  }
  return `${v >= 100 ? Math.round(v) : v.toFixed(1)} ${u}`;
}

export function formatDate(ms: number | null | undefined): string {
  if (!ms) return '—';
  try {
    return new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(ms));
  } catch {
    return new Date(ms).toLocaleString();
  }
}

export function formatNumber(n: number): string {
  try { return new Intl.NumberFormat().format(n); } catch { return String(n); }
}

export function shortHash(hash: string | null | undefined, chars = 16): string {
  if (!hash) return '—';
  return hash.length > chars ? `${hash.slice(0, chars)}…` : hash;
}

// ---------------------------------------------------------------------------
// Permission labels (common runtime permissions, EN/FA short labels)
// ---------------------------------------------------------------------------

const PERM_LABELS: Record<string, { en: string; fa: string }> = {
  'android.permission.INTERNET': { en: 'Internet access', fa: 'دسترسی به اینترنت' },
  'android.permission.ACCESS_NETWORK_STATE': { en: 'Network state', fa: 'وضعیت شبکه' },
  'android.permission.ACCESS_WIFI_STATE': { en: 'Wi-Fi state', fa: 'وضعیت وای‌فای' },
  'android.permission.CAMERA': { en: 'Camera', fa: 'دوربین' },
  'android.permission.RECORD_AUDIO': { en: 'Microphone', fa: 'میکروفون' },
  'android.permission.ACCESS_FINE_LOCATION': { en: 'Precise location', fa: 'موقعیت دقیق' },
  'android.permission.ACCESS_COARSE_LOCATION': { en: 'Approximate location', fa: 'موقعیت تقریبی' },
  'android.permission.ACCESS_BACKGROUND_LOCATION': { en: 'Background location', fa: 'موقعیت در پس‌زمینه' },
  'android.permission.READ_EXTERNAL_STORAGE': { en: 'Read shared storage', fa: 'خواندن حافظه مشترک' },
  'android.permission.WRITE_EXTERNAL_STORAGE': { en: 'Write shared storage', fa: 'نوشتن در حافظه مشترک' },
  'android.permission.READ_MEDIA_IMAGES': { en: 'Photos & videos', fa: 'عکس‌ها و ویدیوها' },
  'android.permission.READ_MEDIA_VIDEO': { en: 'Videos', fa: 'ویدیوها' },
  'android.permission.READ_MEDIA_AUDIO': { en: 'Audio files', fa: 'فایل‌های صوتی' },
  'android.permission.READ_CONTACTS': { en: 'Contacts', fa: 'مخاطبین' },
  'android.permission.WRITE_CONTACTS': { en: 'Contacts (write)', fa: 'مخاطبین (نوشتن)' },
  'android.permission.READ_SMS': { en: 'Read SMS', fa: 'خواندن پیامک' },
  'android.permission.SEND_SMS': { en: 'Send SMS', fa: 'ارسال پیامک' },
  'android.permission.RECEIVE_SMS': { en: 'Receive SMS', fa: 'دریافت پیامک' },
  'android.permission.CALL_PHONE': { en: 'Phone calls', fa: 'تماس تلفنی' },
  'android.permission.READ_PHONE_STATE': { en: 'Phone state', fa: 'وضعیت تلفن' },
  'android.permission.READ_CALENDAR': { en: 'Calendar', fa: 'تقویم' },
  'android.permission.POST_NOTIFICATIONS': { en: 'Notifications', fa: 'اعلان‌ها' },
  'android.permission.BLUETOOTH': { en: 'Bluetooth', fa: 'بلوتوث' },
  'android.permission.BLUETOOTH_CONNECT': { en: 'Bluetooth connect', fa: 'اتصال بلوتوث' },
  'android.permission.NFC': { en: 'NFC', fa: 'NFC' },
  'android.permission.VIBRATE': { en: 'Vibration', fa: 'لرزش' },
  'android.permission.WAKE_LOCK': { en: 'Keep awake', fa: 'روشن نگه‌داشتن صفحه' },
  'android.permission.FOREGROUND_SERVICE': { en: 'Foreground service', fa: 'سرویس پیش‌زمینه' },
  'android.permission.RECEIVE_BOOT_COMPLETED': { en: 'Start on boot', fa: 'شروع هنگام بوت' },
  'android.permission.SYSTEM_ALERT_WINDOW': { en: 'Draw overlays', fa: 'نمایش روی برنامه‌های دیگر' },
  'android.permission.REQUEST_INSTALL_PACKAGES': { en: 'Install other apps', fa: 'نصب برنامه‌های دیگر' },
  'android.permission.QUERY_ALL_PACKAGES': { en: 'See all installed apps', fa: 'مشاهده همه برنامه‌های نصب‌شده' },
  'android.permission.MANAGE_EXTERNAL_STORAGE': { en: 'All-files access', fa: 'دسترسی به همه فایل‌ها' },
  'android.permission.BODY_SENSORS': { en: 'Body sensors', fa: 'حسگرهای بدن' },
  'android.permission.ACTIVITY_RECOGNITION': { en: 'Physical activity', fa: 'فعالیت بدنی' },
  'android.permission.FLASHLIGHT': { en: 'Flashlight', fa: 'چراغ‌قوه' },
  'android.permission.SCHEDULE_EXACT_ALARM': { en: 'Exact alarms', fa: 'هشدارهای دقیق' },
};

export function permissionLabel(permission: string, lang: 'fa' | 'en'): string {
  const known = PERM_LABELS[permission];
  if (known) return lang === 'fa' ? known.fa : known.en;
  const short = permission.replace(/^android\.permission\./, '').replace(/^com\.android\.launcher\.permission\./, '');
  return short.toLowerCase().replace(/_/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase());
}

export function progressBar(fraction: number): HTMLElement {
  const pct = Math.max(0, Math.min(100, Math.round(fraction * 100)));
  return el('div', { class: 'progress', role: 'progressbar', 'aria-valuenow': String(pct) }, [
    el('div', { class: 'progress-fill', style: { width: `${pct}%` } }),
  ]);
}

export function spinner(text?: string): HTMLElement {
  return el('div', { class: 'spinner-wrap' }, [
    el('div', { class: 'spinner' }),
    ...(text ? [el('span', { class: 'muted', text })] : []),
  ]);
}

export function emptyState(iconName: IconName, title: string, subtitle?: string): HTMLElement {
  return el('div', { class: 'empty' }, [
    el('div', { class: 'empty-icon' }, [icon(iconName, 26)]),
    el('div', { class: 'empty-title', text: title }),
    ...(subtitle ? [el('div', { class: 'empty-sub muted', text: subtitle })] : []),
  ]);
}
