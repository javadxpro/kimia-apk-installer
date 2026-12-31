import { bridge } from '../bridge';
import { state } from '../state';
import { el, icon, spinner, toast } from '../ui';
export async function renderRoot(ctx) {
    const { root, t } = ctx;
    root.appendChild(spinner(t('loading')));
    const status = await bridge.call('getRootStatus', { probe: false }).catch(() => state.root);
    if (status)
        state.root = status;
    root.innerHTML = '';
    const st = status?.state ?? 'not_rooted';
    const granted = st === 'granted';
    const header = el('div', { class: 'page-head' }, [
        el('h1', { text: t('root_title') }),
        el('p', { class: 'page-sub muted', text: t('root_subtitle') }),
    ]);
    const stateCard = el('div', { class: `card root-state-card ${granted ? 'is-granted' : ''}` }, [
        el('div', { class: 'hero-icon' }, [icon('cpu', 28)]),
        el('div', { class: 'hero-body' }, [
            el('div', { class: 'card-label', text: t('root_state') }),
            el('div', { class: 'hero-value' }, [
                el('span', {
                    class: `chip ${granted ? 'chip-ok' : st === 'denied' ? 'chip-warn' : 'chip-neutral'}`,
                    text: granted ? t('root_granted') : st === 'denied' ? t('root_denied') : t('root_not_rooted'),
                }),
            ]),
            el('p', { class: 'muted small', text: granted ? t('root_granted_desc') : st === 'denied' ? t('root_denied_desc') : t('root_not_desc') }),
        ]),
        el('div', { class: 'root-actions' }, [
            el('button', {
                class: 'btn btn-primary', onclick: async () => {
                    const s = await bridge.call('requestRoot').catch(() => null);
                    if (s)
                        state.root = s;
                    window.dispatchEvent(new CustomEvent('kimia:root'));
                    ctx.refresh();
                },
            }, [icon('key', 16), el('span', { text: t('root_request') })]),
            el('button', {
                class: 'btn btn-ghost', text: t('root_check'),
                onclick: async () => {
                    const s = await bridge.call('getRootStatus', { force: true, probe: false }).catch(() => null);
                    if (s)
                        state.root = s;
                    ctx.refresh();
                },
            }),
        ]),
    ]);
    const managers = status?.managers ?? [];
    const present = managers.filter((m) => m.present);
    const managerCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('shield', 18), el('span', { text: t('root_manager') })]),
        ...(present.length === 0
            ? [el('div', { class: 'muted', text: t('root_none_detected') })]
            : present.map((m) => el('div', { class: 'row-between pad-row' }, [
                el('span', { text: managerName(m.type) }),
                el('span', { class: 'muted small', text: m.versionName ? `v${m.versionName}` : (m.packageName ?? '') }),
            ]))),
        ...(status?.suPath ? [el('div', { class: 'kv-row' }, [
                el('span', { class: 'muted', text: t('root_su_path') }),
                el('span', { class: 'mono small', text: status.suPath }),
            ])] : []),
    ]);
    const enablesCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('zap', 18), el('span', { text: t('root_enables') })]),
        el('ul', { class: 'checklist' }, [
            checkItem(t('root_enables_install')),
            checkItem(t('root_enables_uninstall')),
            checkItem(t('root_enables_multiuser')),
        ]),
        el('p', { class: 'muted small', text: t('root_optional') }),
    ]);
    const sections = [header, stateCard, el('div', { class: 'grid-2' }, [managerCard, enablesCard])];
    if (granted && status?.users && status.users.length > 0) {
        sections.push(el('div', { class: 'card' }, [
            el('div', { class: 'card-head' }, [icon('queue', 18), el('span', { text: t('root_users') })]),
            ...status.users.map((u) => el('div', { class: 'row-between pad-row' }, [
                el('span', { text: u.name }),
                el('span', { class: 'chip chip-neutral', text: `#${u.id}` }),
            ])),
        ]));
    }
    if (granted) {
        const diagHolder = el('div', { class: 'card' }, [
            el('div', { class: 'card-head' }, [icon('activity', 18), el('span', { text: t('root_diagnostics') })]),
            el('div', { class: 'muted small', text: t('loading') }),
        ]);
        sections.push(diagHolder);
        bridge.call('getRootDiagnostics').then((diag) => {
            diagHolder.innerHTML = '';
            diagHolder.appendChild(el('div', { class: 'card-head' }, [icon('activity', 18), el('span', { text: t('root_diagnostics') })]));
            const rows = Object.entries(diag ?? {}).map(([k, v]) => el('div', { class: 'kv-row' }, [
                el('span', { class: 'muted', text: k }),
                el('span', { class: 'kv-val mono small', text: formatVal(v) }),
            ]));
            diagHolder.append(...(rows.length ? rows : [el('div', { class: 'muted', text: t('common_none') })]));
        }).catch(() => { });
    }
    root.append(...sections);
    ctx.onCleanup(bridge.onEvent((event) => {
        if (event === 'rootStatus')
            ctx.refresh();
    }));
    void toast;
}
function managerName(type) {
    switch (type) {
        case 'magisk': return 'Magisk';
        case 'kernelsu': return 'KernelSU';
        case 'apatch': return 'APatch';
        case 'supersu_superuser': return 'SuperSU / Superuser';
        default: return type;
    }
}
function checkItem(text) {
    return el('li', {}, [icon('check', 15), el('span', { text })]);
}
function formatVal(v) {
    if (v === null || v === undefined)
        return '—';
    if (Array.isArray(v))
        return v.join(', ') || '—';
    return String(v);
}
