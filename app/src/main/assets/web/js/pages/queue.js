import { BridgeError, bridge } from '../bridge';
import { state, syncActiveJobs } from '../state';
import { el, emptyState, formatDate, icon, progressBar, spinner, toast } from '../ui';
export async function renderQueue(ctx) {
    const { root, t } = ctx;
    root.appendChild(spinner(t('loading')));
    const jobs = await bridge.call('getQueue').catch(() => []);
    state.jobs.clear();
    jobs.forEach((j) => state.jobs.set(j.id, j));
    syncActiveJobs();
    window.dispatchEvent(new CustomEvent('kimia:jobs'));
    root.innerHTML = '';
    const header = el('div', { class: 'page-head row-between' }, [
        el('div', {}, [
            el('h1', { text: t('queue_title') }),
            el('p', { class: 'page-sub muted', text: t('queue_subtitle') }),
        ]),
        el('button', {
            class: 'btn btn-soft', text: t('clear_finished'),
            onclick: async () => { await bridge.call('clearFinishedJobs'); ctx.refresh(); },
        }),
    ]);
    const list = el('div', { class: 'job-list' });
    const sorted = [...state.jobs.values()];
    if (sorted.length === 0) {
        list.appendChild(emptyState('queue', t('queue_empty')));
    }
    else {
        sorted.forEach((job) => list.appendChild(jobCard(ctx, job)));
    }
    root.append(header, list);
    let timer;
    const unsub = bridge.onEvent((event, data) => {
        if (event !== 'job')
            return;
        const job = data;
        if (job?.id)
            state.jobs.set(job.id, job);
        syncActiveJobs();
        window.dispatchEvent(new CustomEvent('kimia:jobs'));
        window.clearTimeout(timer);
        timer = window.setTimeout(() => ctx.refresh(), 350);
    });
    ctx.onCleanup(unsub);
}
function stateText(ctx, stateStr) {
    switch (stateStr) {
        case 'queued': return ctx.t('job_queued');
        case 'running': return ctx.t('job_running');
        case 'succeeded': return ctx.t('job_succeeded');
        case 'failed': return ctx.t('job_failed');
        case 'cancelled': return ctx.t('job_cancelled');
        default: return stateStr;
    }
}
function stateChipClass(stateStr) {
    switch (stateStr) {
        case 'succeeded': return 'chip chip-ok';
        case 'failed': return 'chip chip-err';
        case 'cancelled': return 'chip chip-neutral';
        case 'running': return 'chip chip-info';
        default: return 'chip chip-warn';
    }
}
function jobCard(ctx, job) {
    const { t } = ctx;
    const finished = job.state === 'succeeded' || job.state === 'failed' || job.state === 'cancelled';
    const canCancel = job.state === 'running' || job.state === 'queued';
    const canMove = job.state === 'queued';
    const actions = [];
    if (canCancel) {
        actions.push(el('button', {
            class: 'btn btn-danger-soft btn-sm', onclick: async () => {
                await bridge.call('cancelJob', { id: job.id }).catch(() => undefined);
                ctx.refresh();
            },
        }, [icon('ban', 15), el('span', { text: t('common_cancel') })]));
    }
    if (canMove) {
        actions.push(el('button', {
            class: 'icon-btn', title: t('move_up'), 'aria-label': t('move_up'),
            onclick: async () => { await bridge.call('moveJob', { id: job.id, dir: -1 }).catch(() => undefined); ctx.refresh(); },
        }, [icon('up', 16)]));
        actions.push(el('button', {
            class: 'icon-btn', title: t('move_down'), 'aria-label': t('move_down'),
            onclick: async () => { await bridge.call('moveJob', { id: job.id, dir: 1 }).catch(() => undefined); ctx.refresh(); },
        }, [icon('down', 16)]));
    }
    if (job.state === 'failed' || job.state === 'cancelled') {
        actions.push(el('button', {
            class: 'btn btn-soft btn-sm', onclick: async () => {
                try {
                    await bridge.call('retryJob', { id: job.id });
                    ctx.refresh();
                }
                catch (e) {
                    toast(e instanceof BridgeError ? e.message : t('err_generic'), 'err');
                }
            },
        }, [icon('rotate', 15), el('span', { text: t('common_retry') })]));
    }
    return el('div', { class: 'card job-card' }, [
        el('div', { class: 'row-between gap' }, [
            el('div', { class: 'grow' }, [
                el('div', { class: 'job-title', text: job.title }),
                el('div', { class: 'muted small' }, [
                    el('span', { text: `${job.type} • ${formatDate(job.createdAtMs)}` }),
                    ...(job.errorCode ? [el('span', { class: 'err-code', text: ` • ${job.errorCode}` })] : []),
                ]),
            ]),
            el('span', { class: stateChipClass(job.state), text: stateText(ctx, job.state) }),
        ]),
        (job.state === 'running' || job.state === 'queued' || job.progress > 0) ? progressBar(job.progress) : el('span'),
        ...(job.message ? [el('div', { class: 'muted small job-msg', text: job.message })] : []),
        ...(actions.length ? [el('div', { class: 'job-actions' }, actions)] : []),
        ...(finished ? [] : []),
    ]);
}
