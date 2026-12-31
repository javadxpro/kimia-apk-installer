// KIMIA APK Installer — WebView app shell: boot, theming/i18n, navigation,
// global bridge event wiring and drag-&-drop intake.
import { bridge, isNativeAvailable } from './bridge';
import { dirOf, t as translate } from './i18n';
import { state, syncActiveJobs } from './state';
import { el, icon, toast } from './ui';
import { renderDashboard } from './pages/dashboard';
import { renderInstaller } from './pages/installer';
import { renderQueue } from './pages/queue';
import { renderApps } from './pages/apps';
import { renderBackups } from './pages/backups';
import { renderSecurity } from './pages/security';
import { renderTools } from './pages/tools';
import { renderRoot } from './pages/root';
import { renderHistory } from './pages/history';
import { renderSettings } from './pages/settings';
const NAV = [
    { page: 'dashboard', labelKey: 'nav_dashboard', icon: 'home' },
    { page: 'installer', labelKey: 'nav_installer', icon: 'upload' },
    { page: 'queue', labelKey: 'nav_queue', icon: 'queue', badge: true },
    { page: 'apps', labelKey: 'nav_apps', icon: 'grid' },
    { page: 'backups', labelKey: 'nav_backups', icon: 'archive' },
    { page: 'security', labelKey: 'nav_security', icon: 'shield' },
    { page: 'tools', labelKey: 'nav_tools', icon: 'wrench' },
    { page: 'root', labelKey: 'nav_root', icon: 'cpu' },
    { page: 'history', labelKey: 'nav_history', icon: 'clock' },
    { page: 'settings', labelKey: 'nav_settings', icon: 'gear' },
];
const PAGE_RENDERERS = {
    dashboard: renderDashboard,
    installer: renderInstaller,
    queue: renderQueue,
    apps: renderApps,
    backups: renderBackups,
    security: renderSecurity,
    tools: renderTools,
    root: renderRoot,
    history: renderHistory,
    settings: renderSettings,
};
let currentPage = 'dashboard';
let currentParam = undefined;
let pageCleanups = [];
let boot = null;
const rootEl = document.getElementById('app');
function t(key) {
    return translate(state.lang, key);
}
function resolveLang(settings) {
    const pref = settings?.language ?? 'system';
    if (pref === 'fa' || pref === 'en')
        return pref;
    const nav = (navigator.language || '').toLowerCase();
    return nav.startsWith('fa') ? 'fa' : 'en';
}
function resolveTheme(settings) {
    const pref = settings?.theme ?? 'system';
    if (pref === 'dark' || pref === 'light')
        return pref;
    return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}
function applyLangTheme() {
    state.lang = resolveLang(state.settings);
    const html = document.documentElement;
    html.lang = state.lang;
    html.dir = dirOf(state.lang);
    html.dataset.theme = resolveTheme(state.settings);
    document.title = t('app_title');
}
function flaskLogo(size = 34) {
    return el('span', {
        class: 'brand-logo', 'aria-hidden': 'true',
        html: `<svg width="${size}" height="${size}" viewBox="0 0 48 48" fill="none">
      <defs><linearGradient id="kgrad" x1="0" y1="0" x2="48" y2="48">
        <stop offset="0" stop-color="#22d3ee"/><stop offset="1" stop-color="#34d399"/>
      </linearGradient></defs>
      <path d="M19 6h10v5l8.5 15.5A6 6 0 0 1 32.3 36H15.7a6 6 0 0 1-5.2-9.5L19 11z" fill="url(#kgrad)" opacity="0.95"/>
      <path d="M15.5 28h17l3.2 5.8A3.4 3.4 0 0 1 32.8 39H15.2a3.4 3.4 0 0 1-2.9-5.2z" fill="#0b1220" opacity="0.35"/>
      <circle cx="21" cy="33" r="1.8" fill="#e8fbff"/><circle cx="27" cy="30.5" r="1.3" fill="#e8fbff"/>
    </svg>`,
    });
}
function rootChip() {
    const st = state.root?.state ?? 'not_rooted';
    const cls = st === 'granted' ? 'chip chip-ok' : st === 'denied' ? 'chip chip-warn' : 'chip chip-neutral';
    const label = st === 'granted' ? t('root_granted') : st === 'denied' ? t('root_denied') : t('root_not_rooted');
    return el('button', { class: `${cls} chip-btn`, onclick: () => navigate('root') }, [
        icon('cpu', 13),
        el('span', { text: label }),
    ]);
}
function queueBadge() {
    syncActiveJobs();
    const n = state.activeJobs;
    return el('span', { class: 'nav-badge' + (n > 0 ? ' show' : ''), text: n > 0 ? String(n) : '' });
}
function renderShell() {
    rootEl.innerHTML = '';
    const brand = el('div', { class: 'brand' }, [
        flaskLogo(38),
        el('div', { class: 'brand-text' }, [
            el('div', { class: 'brand-title', text: t('app_title') }),
            el('div', { class: 'brand-sub muted', text: t('app_subtitle') }),
        ]),
    ]);
    const navList = el('nav', { class: 'nav-list', 'aria-label': t('app_title') });
    NAV.forEach((item) => {
        const btn = el('button', {
            class: 'nav-item' + (item.page === currentPage ? ' active' : ''),
            'data-page': item.page,
            onclick: () => navigate(item.page),
        }, [
            icon(item.icon, 20),
            el('span', { class: 'nav-label', text: t(item.labelKey) }),
            ...(item.badge ? [queueBadge()] : []),
        ]);
        navList.appendChild(btn);
    });
    const sidebar = el('aside', { class: 'sidebar' }, [
        brand,
        navList,
        el('div', { class: 'sidebar-foot' }, [
            ...(bridge.isPreview ? [el('div', { class: 'preview-pill', text: t('preview_badge') })] : []),
            el('div', { class: 'muted small', text: boot?.app.versionName ? `v${boot.app.versionName}` : '' }),
        ]),
    ]);
    const themeBtn = el('button', {
        class: 'icon-btn', 'aria-label': t('set_theme'), title: t('set_theme'),
        onclick: async () => {
            const cur = document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light';
            const next = cur === 'dark' ? 'light' : 'dark';
            const updated = await bridge.call('setSettings', { theme: next }).catch(() => null);
            if (updated) {
                state.settings = updated;
                applyLangTheme();
            }
        },
    }, [icon(document.documentElement.dataset.theme === 'light' ? 'moon' : 'sun', 19)]);
    const topbar = el('header', { class: 'topbar' }, [
        flaskLogo(30),
        el('div', { class: 'brand-text grow' }, [
            el('div', { class: 'brand-title small', text: t('app_title') }),
        ]),
        ...(bridge.isPreview ? [el('span', { class: 'preview-pill', text: t('preview_badge') })] : []),
        rootChip(),
        themeBtn,
    ]);
    const bottomNav = el('nav', { class: 'bottom-nav', 'aria-label': t('app_title') });
    NAV.filter((n) => n.page !== 'settings').forEach((item) => {
        const btn = el('button', {
            class: 'bnav-item' + (item.page === currentPage ? ' active' : ''),
            'data-page': item.page,
            onclick: () => navigate(item.page),
        }, [
            icon(item.icon, 21),
            el('span', { text: t(item.labelKey) }),
            ...(item.badge ? [queueBadge()] : []),
        ]);
        bottomNav.appendChild(btn);
    });
    // settings accessible from topbar on mobile via dashboard link? Add a compact settings item replacing root in bottom bar is confusing; include all 10 with scroll.
    const settingsBtn = el('button', {
        class: 'bnav-item' + (currentPage === 'settings' ? ' active' : ''),
        'data-page': 'settings',
        onclick: () => navigate('settings'),
    }, [icon('gear', 21), el('span', { text: t('nav_settings') })]);
    bottomNav.appendChild(settingsBtn);
    const page = el('main', { class: 'page', id: 'page' });
    const mainWrap = el('div', { class: 'main-wrap' }, [page]);
    const scrollTop = el('button', { class: 'icon-btn scroll-top hidden', 'aria-label': '↑', onclick: () => window.scrollTo({ top: 0, behavior: 'smooth' }) }, [el('span', { text: '↑' })]);
    rootEl.append(sidebar, topbar, mainWrap, bottomNav, scrollTop);
    window.onscroll = () => {
        scrollTop.classList.toggle('hidden', window.scrollY < 600);
    };
}
function setActiveNav() {
    document.querySelectorAll('[data-page]').forEach((n) => {
        n.classList.toggle('active', n.dataset['page'] === currentPage);
    });
}
function updateBadges() {
    document.querySelectorAll('.nav-badge').forEach((b) => {
        syncActiveJobs();
        b.textContent = state.activeJobs > 0 ? String(state.activeJobs) : '';
        b.classList.toggle('show', state.activeJobs > 0);
    });
}
function runCleanups() {
    pageCleanups.forEach((fn) => { try {
        fn();
    }
    catch { /* ignore */ } });
    pageCleanups = [];
}
async function navigate(page, param) {
    runCleanups();
    currentPage = page;
    currentParam = param;
    setActiveNav();
    const pageEl = document.getElementById('page');
    if (!pageEl)
        return;
    pageEl.innerHTML = '';
    pageEl.classList.remove('page-enter');
    void pageEl.offsetWidth;
    pageEl.classList.add('page-enter');
    window.scrollTo({ top: 0 });
    const ctx = {
        root: pageEl,
        lang: state.lang,
        t,
        navigate,
        refresh: () => { void navigate(currentPage, currentParam); },
        onCleanup: (fn) => { pageCleanups.push(fn); },
        param,
    };
    try {
        await PAGE_RENDERERS[page](ctx);
    }
    catch (e) {
        pageEl.innerHTML = '';
        pageEl.appendChild(el('div', { class: 'card' }, [
            el('div', { class: 'muted', text: t('err_generic') }),
            el('div', { class: 'muted small mono', text: String(e) }),
        ]));
    }
}
function wireGlobalEvents() {
    bridge.onEvent((event, data) => {
        if (event === 'job') {
            const job = data;
            if (job && job.id)
                state.jobs.set(job.id, job);
            syncActiveJobs();
            updateBadges();
            if (job && (job.state === 'succeeded' || job.state === 'failed')) {
                // Toasts for finished jobs when user is elsewhere are handled by pages; keep quiet here.
            }
        }
        else if (event === 'imports') {
            const items = data;
            if (Array.isArray(items))
                state.imports = items;
            else
                void bridge.call('listImports').then((items2) => { state.imports = items2; }).catch(() => null);
        }
        else if (event === 'rootStatus') {
            const st = data;
            if (st)
                state.root = st;
        }
        else if (event === 'navigate') {
            const d = data;
            const page = (d?.page ?? 'installer');
            if (page in PAGE_RENDERERS)
                void navigate(page);
        }
        else if (event === 'repositoryPicked') {
            toast(t('repo_count'), 'ok');
        }
    });
    window.addEventListener('kimia:jobs', updateBadges);
    window.addEventListener('kimia:root', () => {
        renderShell();
        setActiveNav();
    });
    window.addEventListener('kimia:settings', (e) => {
        const detail = e.detail;
        if (detail)
            state.settings = detail;
        applyLangTheme();
        renderShell();
        setActiveNav();
        void navigate(currentPage, currentParam);
    });
    // System theme changes (only matters when theme=system)
    window.matchMedia('(prefers-color-scheme: dark)').addEventListener?.('change', () => {
        if ((state.settings?.theme ?? 'system') === 'system')
            applyLangTheme();
    });
    // Global drag & drop intake -> Installer page with files param.
    window.addEventListener('dragover', (e) => { e.preventDefault(); });
    window.addEventListener('drop', (e) => {
        e.preventDefault();
        const files = Array.from(e.dataTransfer?.files ?? []).filter((f) => /\.(apk|xapk|apkm)$/i.test(f.name));
        if (files.length) {
            void navigate('installer', { files });
        }
    });
}
async function bootApp() {
    const splash = document.getElementById('splash');
    try {
        boot = await bridge.call('getBootstrap').catch(() => null);
    }
    catch {
        boot = null;
    }
    if (boot) {
        state.bootstrap = boot;
        state.settings = boot.settings;
        state.root = boot.root;
    }
    else if (!state.settings) {
        state.settings = {
            theme: 'dark', language: 'system', engineMode: 'auto',
            confirmBeforeInstall: true, allowDowngradeDefault: false,
            grantAllDefault: false, keepHistory: true,
        };
    }
    applyLangTheme();
    renderShell();
    wireGlobalEvents();
    // Warm state used by badges/cards.
    const [jobs, imports] = await Promise.all([
        bridge.call('getQueue').catch(() => []),
        bridge.call('listImports').catch(() => []),
    ]);
    jobs.forEach((j) => state.jobs.set(j.id, j));
    state.imports = imports;
    syncActiveJobs();
    updateBadges();
    if (bridge.isPreview) {
        // Visible honesty: preview banner inside installer/dashboard contexts.
        // (A persistent pill already lives in the shell.)
    }
    if (!isNativeAvailable) {
        setTimeout(() => toast(t('preview_note'), 'info'), 600);
    }
    const deepLink = window.__KIMIA_OPEN_PAGE__;
    const initial = deepLink && deepLink in PAGE_RENDERERS ? deepLink : 'dashboard';
    await navigate(initial);
    if (splash) {
        splash.classList.add('hide');
        setTimeout(() => splash.remove(), 450);
    }
}
// Boot: splash MUST always clear, even if a page renderer throws —
// otherwise the app hangs forever on the loading screen.
bootApp()
    .catch((err) => {
    console.error('KIMIA boot failed:', err);
})
    .finally(() => {
    const splash = document.getElementById('splash');
    if (splash) {
        splash.classList.add('hide');
        setTimeout(() => splash.remove(), 450);
    }
});
