import { bridge } from '../bridge';
import { confirmDialog, el, emptyState, formatDate, icon, spinner, toast } from '../ui';
const TYPES = ['', 'install', 'uninstall', 'backup', 'restore', 'extract', 'verify', 'scan', 'system'];
export async function renderHistory(ctx) {
    const { root, t } = ctx;
    root.appendChild(spinner(t('loading')));
    let filter = '';
    const data = await bridge.call('getHistory', { limit: 200 }).catch(() => null);
    let entries = data?.entries ?? [];
    root.innerHTML = '';
    const filterSelect = el('select', {
        class: 'select', onchange: () => { filter = filterSelect.value; draw(); },
    }, TYPES.map((ty) => el('option', {
        value: ty, text: ty === '' ? t('type_all') : t(('type_' + ty)),
    })));
    const header = el('div', { class: 'page-head row-between' }, [
        el('div', {}, [
            el('h1', { text: t('history_title') }),
            el('p', { class: 'page-sub muted', text: t('history_subtitle') }),
        ]),
        el('div', { class: 'head-actions' }, [
            filterSelect,
            el('button', {
                class: 'btn btn-soft', onclick: async () => {
                    await bridge.call('exportHistory').catch(() => null);
                    toast(t('toast_saved'));
                },
            }, [icon('share', 15), el('span', { text: t('common_export') })]),
            el('button', {
                class: 'btn btn-danger-soft', onclick: async () => {
                    const ok = await confirmDialog({ title: t('history_clear'), body: t('confirm_clear_body'), danger: true, confirmText: t('common_clear') });
                    if (!ok)
                        return;
                    await bridge.call('clearHistory').catch(() => null);
                    entries = [];
                    draw();
                },
            }, [icon('trash', 15), el('span', { text: t('history_clear') })]),
        ]),
    ]);
    const list = el('div', { class: 'history-list' });
    function draw() {
        list.innerHTML = '';
        const visible = filter ? entries.filter((e) => e.type === filter) : entries;
        if (visible.length === 0) {
            list.appendChild(emptyState('clock', t('history_empty')));
            return;
        }
        visible.forEach((e) => {
            list.appendChild(el('div', { class: 'card history-card' }, [
                el('div', { class: 'row-between gap' }, [
                    el('span', { class: 'chip chip-neutral', text: t(('type_' + e.type)) }),
                    el('span', { class: `chip ${e.status === 'success' ? 'chip-ok' : e.status === 'failed' ? 'chip-err' : 'chip-neutral'}`, text: e.status }),
                    el('span', { class: 'muted small grow', text: formatDate(e.timestampMs) }),
                ]),
                el('div', { class: 'history-title', text: e.title }),
                ...(e.target ? [el('div', { class: 'muted small mono', text: e.target })] : []),
                ...(e.detail ? [el('div', { class: 'muted small', text: e.detail })] : []),
                ...(e.engine ? [el('div', { class: 'muted small' }, [el('span', { text: `${t('sheet_mode')}: ${e.engine}` })])] : []),
            ]));
        });
    }
    draw();
    root.append(header, list);
}
