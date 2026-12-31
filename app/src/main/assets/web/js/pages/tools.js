import { BridgeError, bridge } from '../bridge';
import { state } from '../state';
import { confirmDialog, el, emptyState, formatBytes, formatDate, icon, openModal, permissionLabel, progressBar, spinner, toast, } from '../ui';
export async function renderTools(ctx) {
    const { root, t } = ctx;
    const initial = (typeof ctx.param === 'string' ? ctx.param : 'repository');
    root.innerHTML = '';
    const header = el('div', { class: 'page-head' }, [
        el('h1', { text: t('tools_title') }),
    ]);
    const tabsWrap = el('div', { class: 'tabs' });
    const body = el('div', { class: 'tab-body' });
    const tabDefs = [
        { id: 'repository', label: t('tab_repository'), icon: 'folder' },
        { id: 'compare', label: t('tab_compare'), icon: 'scale' },
        { id: 'storage', label: t('tab_storage'), icon: 'drive' },
        { id: 'profiles', label: t('tab_profiles'), icon: 'listPlus' },
        { id: 'diagnostics', label: t('tab_diagnostics'), icon: 'activity' },
        { id: 'export', label: t('tab_export'), icon: 'share' },
    ];
    let current = initial;
    const tabButtons = new Map();
    tabDefs.forEach((d) => {
        const btn = el('button', {
            class: 'tab-btn' + (d.id === current ? ' active' : ''),
            onclick: () => { void show(d.id); },
        }, [icon(d.icon, 15), el('span', { text: d.label })]);
        tabButtons.set(d.id, btn);
        tabsWrap.appendChild(btn);
    });
    async function show(tab) {
        current = tab;
        tabButtons.forEach((b, k) => b.classList.toggle('active', k === tab));
        body.innerHTML = '';
        body.appendChild(spinner(t('loading')));
        try {
            if (tab === 'repository')
                await renderRepository(ctx, body);
            else if (tab === 'compare')
                await renderCompare(ctx, body);
            else if (tab === 'storage')
                await renderStorage(ctx, body);
            else if (tab === 'profiles')
                await renderProfiles(ctx, body);
            else if (tab === 'diagnostics')
                await renderDiagnostics(ctx, body);
            else
                renderExport(ctx, body);
        }
        catch (e) {
            body.innerHTML = '';
            body.appendChild(el('div', { class: 'muted', text: e instanceof BridgeError ? e.message : t('err_generic') }));
        }
    }
    root.append(header, tabsWrap, body);
    void show(current);
}
// ---------------------------------------------------------------------------
// Repository
// ---------------------------------------------------------------------------
async function renderRepository(ctx, body) {
    const { t } = ctx;
    body.innerHTML = '';
    const statusLine = el('div', { class: 'muted small' });
    const controls = el('div', { class: 'inline-actions' }, [
        el('button', {
            class: 'btn btn-soft', onclick: async () => { await bridge.call('pickDirectory').catch(() => null); },
        }, [icon('folder', 15), el('span', { text: t('repo_pick') })]),
        el('button', {
            class: 'btn btn-primary', onclick: async () => {
                const res = await bridge.call('scanRepository').catch(() => null);
                if (res)
                    toast(`${res.count} ${t('repo_count')}${res.truncated ? ` (${t('repo_truncated')})` : ''}`);
                await draw();
            },
        }, [icon('refresh', 15), el('span', { text: t('repo_scan') })]),
        el('button', {
            class: 'btn btn-ghost', text: t('common_refresh'), onclick: () => { void draw(); },
        }),
    ]);
    const list = el('div', { class: 'repo-list' });
    async function draw() {
        const res = await bridge.call('listRepository').catch(() => null);
        statusLine.textContent = res?.hasDirectory ? t('repo_dir_status') + ': ✓' : t('repo_no_dir');
        list.innerHTML = '';
        const entries = res?.entries ?? [];
        if (!entries.length) {
            list.appendChild(emptyState('folder', t('repo_empty')));
            return;
        }
        entries.slice(0, 300).forEach((e) => {
            list.appendChild(el('div', { class: 'card repo-row' }, [
                el('div', { class: 'row-between gap' }, [
                    icon('box', 18),
                    el('div', { class: 'grow' }, [
                        el('div', { class: 'ellipsis', text: e.name }),
                        el('div', { class: 'muted small', text: `${formatBytes(e.sizeBytes)} • ${e.source}${e.modifiedAtMs ? ` • ${formatDate(e.modifiedAtMs)}` : ''}` }),
                    ]),
                    el('span', { class: 'chip chip-neutral', text: e.kind }),
                ]),
                el('div', { class: 'row-actions' }, [
                    el('button', {
                        class: 'btn btn-ghost btn-sm', text: t('common_inspect'),
                        onclick: async () => {
                            const insp = await bridge.call('inspectRepo', { id: e.id, hash: true }).catch(() => null);
                            if (insp?.importId) {
                                state.inspections.set(insp.importId, insp);
                                toast(t('queued_toast'), 'info');
                                ctx.navigate('installer', { importId: insp.importId });
                            }
                        },
                    }),
                    el('button', {
                        class: 'btn btn-primary btn-sm', text: t('common_install'),
                        onclick: async () => {
                            const insp = await bridge.call('inspectRepo', { id: e.id, hash: false }).catch(() => null);
                            if (insp?.importId) {
                                state.inspections.set(insp.importId, insp);
                                ctx.navigate('installer', { importId: insp.importId });
                            }
                        },
                    }),
                ]),
            ]));
        });
    }
    body.append(statusLine, controls, list);
    await draw();
    const unsub = bridge.onEvent((event) => {
        if (event === 'repository' || event === 'imports' || event === 'repositoryPicked')
            void draw();
    });
    ctx.onCleanup(unsub);
}
// ---------------------------------------------------------------------------
// Comparator
// ---------------------------------------------------------------------------
async function renderCompare(ctx, body) {
    const { t, lang } = ctx;
    body.innerHTML = '';
    const imports = state.imports.length ? state.imports : await bridge.call('listImports').catch(() => []);
    state.imports = imports;
    const appsRes = await bridge.call('listApps', { sort: 'name' }).catch(() => null);
    function sideSelect(onChange) {
        const sel = el('select', { class: 'select wide', onchange: () => onChange?.() });
        sel.appendChild(el('option', { value: '', text: t('common_none') }));
        const importGroup = el('optgroup', { label: t('imports_title') });
        imports.forEach((i) => importGroup.appendChild(el('option', { value: `import:${i.id}`, text: i.name })));
        const appGroup = el('optgroup', { label: t('nav_apps') });
        (appsRes?.apps ?? []).slice(0, 400).forEach((a) => appGroup.appendChild(el('option', { value: `package:${a.packageName}`, text: `${a.label} (${a.packageName})` })));
        sel.append(importGroup, appGroup);
        return sel;
    }
    const selA = sideSelect();
    const selB = sideSelect();
    const compareBtn = el('button', {
        class: 'btn btn-primary', text: t('compare_btn'),
        onclick: async () => { await runCompare(); },
    });
    const output = el('div', { id: 'compare-out' });
    body.append(el('div', { class: 'field' }, [el('label', { class: 'field-label', text: t('compare_a') }), selA]), el('div', { class: 'field' }, [el('label', { class: 'field-label', text: t('compare_b') }), selB]), compareBtn, output);
    function parseSide(v) {
        if (!v)
            return null;
        const [kind, ...rest] = v.split(':');
        const id = rest.join(':');
        return kind === 'import' ? { kind: 'import', id } : { kind: 'package', packageName: id };
    }
    async function runCompare() {
        const a = parseSide(selA.value);
        const b = parseSide(selB.value);
        if (!a || !b) {
            toast(t('common_none'), 'info');
            return;
        }
        output.innerHTML = '';
        output.appendChild(spinner(t('loading')));
        const cmp = await bridge.call('comparePackages', { a, b }).catch(() => null);
        output.innerHTML = '';
        if (!cmp) {
            toast(t('err_generic'), 'err');
            return;
        }
        const deltaKey = cmp.versionDelta === 'upgrade' ? 'delta_upgrade' : cmp.versionDelta === 'downgrade' ? 'delta_downgrade' : cmp.versionDelta === 'same' ? 'delta_same' : 'delta_unknown';
        output.appendChild(el('div', { class: 'chip-row' }, [
            el('span', { class: `chip ${cmp.samePackage ? 'chip-ok' : 'chip-warn'}`, text: cmp.samePackage ? t('compare_same_pkg') : t('compare_diff_pkg') }),
            el('span', { class: 'chip chip-info', text: `B: ${t(deltaKey)}` }),
            el('span', { class: `chip ${cmp.signerSame === true ? 'chip-ok' : cmp.signerSame === false ? 'chip-err' : 'chip-neutral'}`, text: `${t('matches_installed')}: ${cmp.signerSame === null ? t('common_unknown') : cmp.signerSame ? t('common_yes') : t('common_no')}` }),
        ]));
        const table = el('div', { class: 'compare-table' }, [
            el('div', { class: 'compare-head' }, [
                el('span', { text: '—' }),
                el('span', { class: 'ellipsis', text: cmp.aLabel ?? 'A' }),
                el('span', { class: 'ellipsis', text: cmp.bLabel ?? 'B' }),
            ]),
            ...cmp.rows.map((r) => el('div', { class: 'compare-row' + (r.same ? '' : ' diff') }, [
                el('span', { class: 'muted', text: t(('field_' + r.field)) }),
                el('span', { class: 'ellipsis', text: r.a }),
                el('span', { class: 'ellipsis', text: r.b }),
            ])),
        ]);
        output.appendChild(table);
        if (cmp.permissionsAdded.length || cmp.permissionsRemoved.length) {
            output.appendChild(el('div', { class: 'card' }, [
                ...(cmp.permissionsAdded.length ? [el('div', {}, [
                        el('div', { class: 'field-label', text: t('perms_added') }),
                        el('div', { class: 'perm-chips' }, cmp.permissionsAdded.map((p) => el('span', { class: 'chip chip-warn', title: p, text: permissionLabel(p, lang) }))),
                    ])] : []),
                ...(cmp.permissionsRemoved.length ? [el('div', {}, [
                        el('div', { class: 'field-label', text: t('perms_removed') }),
                        el('div', { class: 'perm-chips' }, cmp.permissionsRemoved.map((p) => el('span', { class: 'chip chip-neutral', title: p, text: permissionLabel(p, lang) }))),
                    ])] : []),
            ]));
        }
    }
}
// ---------------------------------------------------------------------------
// Storage
// ---------------------------------------------------------------------------
async function renderStorage(ctx, body) {
    const { t } = ctx;
    body.innerHTML = '';
    const stats = await bridge.call('getStorageStats').catch(() => null);
    if (!stats) {
        body.appendChild(el('div', { class: 'muted', text: t('err_generic') }));
        return;
    }
    const total = stats.internalTotalBytes || 1;
    const usedPct = Math.round(((total - stats.internalAvailableBytes) / total) * 100);
    body.appendChild(el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('drive', 18), el('span', { text: t('storage_title') })]),
        el('div', { class: 'big-stat' }, [
            el('span', { text: formatBytes(stats.internalAvailableBytes) }),
            el('span', { class: 'muted small', text: `${t('storage_free')} / ${formatBytes(total)}` }),
        ]),
        progressBar(stats.internalAvailableBytes / total),
        el('div', { class: 'muted small', text: `${usedPct}% ${t('storage_used')}` }),
    ]));
    body.appendChild(el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('db', 18), el('span', { text: t('storage_own') })]),
        ...Object.entries(stats.appOwnBytes).map(([k, v]) => el('div', { class: 'kv-row' }, [
            el('span', { class: 'muted mono small', text: k }),
            el('span', { text: formatBytes(v) }),
        ])),
        el('div', { class: 'inline-actions' }, [
            el('button', {
                class: 'btn btn-soft btn-sm', onclick: async () => {
                    await bridge.call('findDuplicates', { scope: 'imports' }).catch(() => null);
                    toast(t('queue_title'), 'info');
                    ctx.navigate('queue');
                },
            }, [icon('search', 14), el('span', { text: 'Duplicates (imports)' })]),
        ]),
    ]));
    if (stats.topApps.length) {
        body.appendChild(el('div', { class: 'card' }, [
            el('div', { class: 'card-head' }, [icon('grid', 18), el('span', { text: t('storage_top') })]),
            ...stats.topApps.map((a) => el('div', { class: 'kv-row' }, [
                el('span', { class: 'grow ellipsis', text: a.label }),
                el('span', { class: 'muted small mono ellipsis', text: a.packageName }),
                el('span', { text: formatBytes(a.sizeBytes) }),
            ])),
            el('p', { class: 'muted small', text: t('storage_note') }),
        ]));
    }
}
// ---------------------------------------------------------------------------
// Profiles
// ---------------------------------------------------------------------------
async function renderProfiles(ctx, body) {
    const { t } = ctx;
    body.innerHTML = '';
    const holder = el('div', {});
    const headerRow = el('div', { class: 'row-between' }, [
        el('h3', { text: t('profiles_title') }),
        el('button', {
            class: 'btn btn-primary btn-sm', onclick: () => { void editProfile(ctx, null, draw); },
        }, [icon('listPlus', 15), el('span', { text: t('profile_add') })]),
    ]);
    async function draw() {
        const profiles = await bridge.call('listProfiles').catch(() => []);
        holder.innerHTML = '';
        if (!profiles.length) {
            holder.appendChild(emptyState('listPlus', t('profiles_empty')));
            return;
        }
        profiles.forEach((p) => {
            holder.appendChild(el('div', { class: 'card profile-card' }, [
                el('div', { class: 'row-between gap' }, [
                    el('div', { class: 'grow' }, [
                        el('div', { class: 'profile-name', text: p.name }),
                        el('div', { class: 'chip-row' }, [
                            el('span', { class: 'chip chip-info', text: p.mode }),
                            ...(p.allowDowngrade ? [el('span', { class: 'chip chip-warn', text: t('profile_downgrade') })] : []),
                            ...(p.grantAllRuntimePermissions ? [el('span', { class: 'chip chip-neutral', text: t('profile_grant') })] : []),
                            ...(p.allowTestOnly ? [el('span', { class: 'chip chip-neutral', text: t('profile_test') })] : []),
                            ...(p.userId !== null && p.userId !== undefined ? [el('span', { class: 'chip chip-neutral', text: `user ${p.userId}` })] : []),
                        ]),
                    ]),
                    el('button', {
                        class: 'icon-btn', 'aria-label': t('common_edit'), title: t('common_edit'),
                        onclick: () => { void editProfile(ctx, p, draw); },
                    }, [icon('gear', 16)]),
                    el('button', {
                        class: 'icon-btn danger', 'aria-label': t('common_delete'), title: t('common_delete'),
                        onclick: async () => {
                            const ok = await confirmDialog({ title: t('confirm_delete_title'), body: t('confirm_delete_body'), danger: true, confirmText: t('common_delete') });
                            if (!ok)
                                return;
                            await bridge.call('deleteProfile', { id: p.id }).catch(() => null);
                            toast(t('toast_deleted'));
                            void draw();
                        },
                    }, [icon('trash', 16)]),
                ]),
            ]));
        });
    }
    body.append(headerRow, holder);
    await draw();
}
async function editProfile(ctx, existing, done) {
    const { t } = ctx;
    const p = existing ?? {
        id: `profile-${Date.now()}`, name: '', mode: 'AUTO',
        allowDowngrade: false, grantAllRuntimePermissions: false, allowTestOnly: false,
        userId: null, createdAtMs: Date.now(),
    };
    const nameInput = el('input', { class: 'input wide', value: p.name, placeholder: t('profile_name') });
    const modeSelect = el('select', { class: 'select wide' }, [
        el('option', { value: 'AUTO', text: t('mode_auto') }),
        el('option', { value: 'ROOT', text: t('mode_root') }),
        el('option', { value: 'STANDARD', text: t('mode_standard') }),
    ]);
    modeSelect.value = p.mode;
    const downgradeInput = el('input', { type: 'checkbox', class: 'switch-input', checked: p.allowDowngrade });
    const grantInput = el('input', { type: 'checkbox', class: 'switch-input', checked: p.grantAllRuntimePermissions });
    const testInput = el('input', { type: 'checkbox', class: 'switch-input', checked: p.allowTestOnly });
    const userInput = el('input', { type: 'number', class: 'input wide', value: p.userId !== null && p.userId !== undefined ? String(p.userId) : '', placeholder: '0' });
    const body = el('div', { class: 'sheet-body' }, [
        el('div', { class: 'field' }, [el('label', { class: 'field-label', text: t('profile_name') }), nameInput]),
        el('div', { class: 'field' }, [el('label', { class: 'field-label', text: t('profile_mode') }), modeSelect]),
        switchField(t('profile_downgrade'), downgradeInput),
        switchField(t('profile_grant'), grantInput),
        switchField(t('profile_test'), testInput),
        el('div', { class: 'field' }, [el('label', { class: 'field-label', text: t('profile_userid') }), userInput]),
        el('div', { class: 'modal-actions' }, [
            el('button', {
                class: 'btn btn-primary', text: t('common_save'),
                onclick: async () => {
                    const name = nameInput.value.trim();
                    if (!name) {
                        toast(t('profile_name'), 'err');
                        return;
                    }
                    const userNum = userInput.value.trim() === '' ? null : Number(userInput.value);
                    await bridge.call('saveProfile', {
                        profile: {
                            ...p, name, mode: modeSelect.value,
                            allowDowngrade: downgradeInput.checked,
                            grantAllRuntimePermissions: grantInput.checked,
                            allowTestOnly: testInput.checked,
                            userId: Number.isFinite(userNum) ? userNum : null,
                        },
                    }).catch((e) => toast(e instanceof BridgeError ? e.message : t('err_generic'), 'err'));
                    toast(t('toast_saved'));
                    close();
                    done();
                },
            }),
        ]),
    ]);
    const close = openModal(existing ? t('common_edit') : t('profile_add'), body);
}
function switchField(label, input) {
    return el('label', { class: 'switch-row' }, [
        el('span', { class: 'switch-text', text: label }),
        el('span', { class: 'switch' }, [input, el('span', { class: 'switch-track' })]),
    ]);
}
// ---------------------------------------------------------------------------
// Diagnostics
// ---------------------------------------------------------------------------
async function renderDiagnostics(ctx, body) {
    const { t } = ctx;
    body.innerHTML = '';
    const holder = el('div', {});
    const actions = el('div', { class: 'inline-actions' }, [
        el('button', {
            class: 'btn btn-soft', onclick: () => { void draw(); },
        }, [icon('refresh', 15), el('span', { text: t('diag_refresh') })]),
        el('button', {
            class: 'btn btn-soft', onclick: async () => {
                const data = await bridge.call('getDiagnostics').catch(() => null);
                if (!data)
                    return;
                const text = JSON.stringify(data, null, 2);
                try {
                    await navigator.clipboard.writeText(text);
                    toast(t('diag_copied'));
                }
                catch {
                    const ta = el('textarea', { class: 'input mono', rows: 10, readonly: true, value: text });
                    const b = el('div', {}, [ta]);
                    openModal(t('diag_title'), b, { wide: true });
                }
            },
        }, [icon('copy', 15), el('span', { text: t('diag_copy') })]),
        el('button', {
            class: 'btn btn-primary', onclick: async () => {
                await bridge.call('exportDiagnostics').catch(() => null);
            },
        }, [icon('share', 15), el('span', { text: t('diag_export') })]),
    ]);
    async function draw() {
        const data = await bridge.call('getDiagnostics').catch(() => null);
        holder.innerHTML = '';
        if (!data) {
            holder.appendChild(el('div', { class: 'muted', text: t('err_generic') }));
            return;
        }
        const sections = [
            { title: t('diag_section_device'), obj: asObj(data['device']) },
            { title: t('diag_section_root'), obj: asObj(data['root']) ?? { state: data['root'] } },
            { title: t('app_title'), obj: asObj(data['app']) },
            { title: 'WebView', obj: asObj(data['webView']) },
        ];
        sections.forEach((s) => {
            if (!s.obj)
                return;
            holder.appendChild(el('div', { class: 'card' }, [
                el('div', { class: 'card-head', text: s.title }),
                ...Object.entries(s.obj).map(([k, v]) => el('div', { class: 'kv-row' }, [
                    el('span', { class: 'muted small', text: k }),
                    el('span', { class: 'kv-val mono small', text: formatVal(v) }),
                ])),
            ]));
        });
        holder.appendChild(el('details', { class: 'card' }, [
            el('summary', { text: 'JSON' }),
            el('pre', { class: 'diag-json mono', text: JSON.stringify(data, null, 2) }),
        ]));
    }
    body.append(actions, holder);
    await draw();
}
function asObj(v) {
    return v !== null && typeof v === 'object' && !Array.isArray(v) ? v : null;
}
function formatVal(v) {
    if (v === null || v === undefined)
        return '—';
    if (Array.isArray(v))
        return v.map((x) => (typeof x === 'object' ? JSON.stringify(x) : String(x))).join(', ');
    if (typeof v === 'object')
        return JSON.stringify(v);
    return String(v);
}
// ---------------------------------------------------------------------------
// Export Center
// ---------------------------------------------------------------------------
function renderExport(ctx, body) {
    const { t } = ctx;
    body.innerHTML = '';
    body.append(el('div', { class: 'notice notice-info' }, [icon('info', 15), el('span', { text: t('export_note') })]), el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('share', 18), el('span', { text: t('export_title') })]),
        el('div', { class: 'export-actions' }, [
            el('button', {
                class: 'btn btn-soft', onclick: async () => { await bridge.call('exportHistory').catch(() => null); toast(t('toast_saved')); },
            }, [icon('clock', 15), el('span', { text: t('export_history') })]),
            el('button', {
                class: 'btn btn-soft', onclick: async () => { await bridge.call('exportDiagnostics').catch(() => null); toast(t('toast_saved')); },
            }, [icon('activity', 15), el('span', { text: t('export_diag') })]),
        ]),
    ]));
}
