import { bridge } from '../bridge';
import { state, syncActiveJobs } from '../state';
import { el, emptyState, formatBytes, formatDate, icon, progressBar, spinner } from '../ui';
export async function renderDashboard(ctx) {
    const { root, t } = ctx;
    root.appendChild(spinner(t('loading')));
    const [storage, history, backups] = await Promise.all([
        bridge.call('getStorageStats').catch(() => null),
        bridge.call('getHistory', { limit: 5 }).catch(() => null),
        bridge.call('listBackups').catch(() => []),
    ]);
    root.innerHTML = '';
    const boot = state.bootstrap;
    const rootState = state.root?.state ?? 'not_rooted';
    const header = el('div', { class: 'page-head' }, [
        el('div', {}, [
            el('h1', { text: t('dash_title') }),
            el('p', { class: 'page-sub muted', text: t('dash_subtitle') }),
        ]),
    ]);
    // Root card
    const rootCard = el('div', { class: 'card hero-card' }, [
        el('div', { class: 'hero-icon' }, [icon('cpu', 26)]),
        el('div', { class: 'hero-body' }, [
            el('div', { class: 'card-label', text: t('dash_root') }),
            el('div', { class: 'hero-value' }, [
                el('span', {
                    class: `chip ${rootState === 'granted' ? 'chip-ok' : rootState === 'denied' ? 'chip-warn' : 'chip-neutral'}`,
                    text: rootState === 'granted' ? t('root_granted') : rootState === 'denied' ? t('root_denied') : t('root_not_rooted'),
                }),
            ]),
            el('div', { class: 'muted small', text: rootState === 'granted' ? t('root_granted_desc') : rootState === 'denied' ? t('root_denied_desc') : t('root_optional') }),
        ]),
        el('button', { class: 'btn btn-soft', text: t('nav_root'), onclick: () => ctx.navigate('root') }),
    ]);
    // Device card
    const deviceCard = boot ? el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('smartphone', 18), el('span', { text: t('dash_device') })]),
        el('div', { class: 'kv' }, [
            kv(t('common_name'), `${boot.device.manufacturer} ${boot.device.model}`),
            kv('Android', `${boot.device.androidRelease ?? '—'} (API ${boot.device.sdkInt})`),
            kv('ABI', boot.device.supportedAbis.join(', ') || '—'),
            kv(t('about_version'), `${boot.app.versionName ?? '—'}`),
        ]),
    ]) : el('div', { class: 'card' }, [el('div', { class: 'muted', text: '—' })]);
    // Storage card
    let storageCard;
    if (storage) {
        const total = storage.internalTotalBytes || 1;
        const freePct = Math.round((storage.internalAvailableBytes / total) * 100);
        storageCard = el('div', { class: 'card' }, [
            el('div', { class: 'card-head' }, [icon('drive', 18), el('span', { text: t('dash_storage_free') })]),
            el('div', { class: 'big-stat' }, [
                el('span', { text: formatBytes(storage.internalAvailableBytes) }),
                el('span', { class: 'muted small', text: `/ ${formatBytes(storage.internalTotalBytes)}` }),
            ]),
            progressBar(storage.internalAvailableBytes / total),
            el('div', { class: 'muted small', text: `${freePct}% ${t('storage_free')} • ${formatBytes(total - storage.internalAvailableBytes)} ${t('storage_used')}` }),
        ]);
    }
    else {
        storageCard = el('div', { class: 'card' }, [el('div', { class: 'muted', text: '—' })]);
    }
    // Stat tiles
    syncActiveJobs();
    const tiles = el('div', { class: 'tiles' }, [
        tile('download', String(state.imports.length), t('dash_imports'), () => ctx.navigate('installer')),
        tile('archive', String(backups?.length ?? 0), t('dash_backups'), () => ctx.navigate('backups')),
        tile('queue', String(state.activeJobs), t('dash_queue'), () => ctx.navigate('queue')),
        tile('grid', '—', t('nav_apps'), () => ctx.navigate('apps')),
    ]);
    // Queue snapshot
    const active = Array.from(state.jobs.values()).filter((j) => j.state === 'running' || j.state === 'queued');
    const queueCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [
            icon('queue', 18), el('span', { text: t('dash_queue') }),
            el('button', { class: 'btn btn-ghost btn-sm', text: t('dash_view_queue'), onclick: () => ctx.navigate('queue') }),
        ]),
        ...(active.length === 0
            ? [el('div', { class: 'muted', text: t('dash_no_jobs') })]
            : active.slice(0, 4).map((job) => el('div', { class: 'mini-job' }, [
                el('div', { class: 'mini-job-top' }, [
                    el('span', { class: 'grow ellipsis', text: job.title }),
                    el('span', { class: 'muted small', text: `${Math.round(job.progress * 100)}%` }),
                ]),
                progressBar(job.progress),
                ...(job.message ? [el('div', { class: 'muted small ellipsis', text: job.message })] : []),
            ]))),
    ]);
    // Quick actions
    const quick = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('zap', 18), el('span', { text: t('dash_quick') })]),
        el('div', { class: 'quick-grid' }, [
            quickBtn('upload', t('qa_import'), () => ctx.navigate('installer')),
            quickBtn('folder', t('qa_repository'), () => ctx.navigate('tools', 'repository')),
            quickBtn('shield', t('qa_security'), () => ctx.navigate('security')),
            quickBtn('activity', t('qa_diagnostics'), () => ctx.navigate('tools', 'diagnostics')),
        ]),
    ]);
    // Recent history
    const entries = history?.entries ?? [];
    const recent = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [
            icon('clock', 18), el('span', { text: t('dash_recent') }),
            el('button', { class: 'btn btn-ghost btn-sm', text: t('nav_history'), onclick: () => ctx.navigate('history') }),
        ]),
        ...(entries.length === 0
            ? [emptyState('clock', t('dash_no_history'))]
            : entries.map((h) => el('div', { class: 'history-row' }, [
                el('span', { class: `chip chip-${h.status === 'success' ? 'ok' : h.status === 'failed' ? 'err' : 'neutral'}`, text: t(('type_' + h.type)) }),
                el('span', { class: 'grow ellipsis', text: h.title }),
                el('span', { class: 'muted small', text: formatDate(h.timestampMs) }),
            ]))),
    ]);
    root.append(header, rootCard, tiles, el('div', { class: 'grid-2' }, [deviceCard, storageCard]), el('div', { class: 'grid-2' }, [queueCard, quick]), recent);
    let refreshTimer;
    const unsub = bridge.onEvent((event) => {
        if (event === 'job' || event === 'imports') {
            window.clearTimeout(refreshTimer);
            refreshTimer = window.setTimeout(() => ctx.refresh(), 450);
        }
    });
    ctx.onCleanup(unsub);
}
function kv(k, v) {
    return el('div', { class: 'kv-row' }, [
        el('span', { class: 'muted', text: k }),
        el('span', { class: 'kv-val', text: v }),
    ]);
}
function tile(iconName, value, label, onclick) {
    return el('button', { class: 'tile', onclick }, [
        el('span', { class: 'tile-icon' }, [icon(iconName, 20)]),
        el('span', { class: 'tile-value', text: value }),
        el('span', { class: 'tile-label muted', text: label }),
    ]);
}
function quickBtn(iconName, label, onclick) {
    return el('button', { class: 'quick-btn', onclick }, [
        icon(iconName, 20),
        el('span', { text: label }),
    ]);
}
