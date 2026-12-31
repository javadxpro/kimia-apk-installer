import { BridgeError, bridge } from '../bridge';
import { state } from '../state';
import { el, formatBytes, formatDate, icon, permissionLabel, shortHash, spinner, toast, } from '../ui';
export async function renderSecurity(ctx) {
    const { root, t, lang } = ctx;
    const param = (ctx.param ?? {});
    root.innerHTML = '';
    const header = el('div', { class: 'page-head' }, [
        el('h1', { text: t('security_title') }),
        el('p', { class: 'page-sub muted', text: t('security_subtitle') }),
    ]);
    const disclaimer = el('div', { class: 'notice notice-warn' }, [icon('shield', 16), el('span', { text: t('security_disclaimer') })]);
    let mode = param.importId ? 'import' : 'import';
    const modeSeg = el('div', { class: 'segmented' });
    const mImport = el('button', { class: 'seg-btn', text: t('sec_source_import'), onclick: () => setMode('import') });
    const mApp = el('button', { class: 'seg-btn', text: t('sec_source_app'), onclick: () => setMode('package') });
    modeSeg.append(mImport, mApp);
    const importSelect = el('select', { class: 'select wide' });
    const appSelect = el('select', { class: 'select wide' });
    const pickWrap = el('div', { class: 'field' }, [importSelect]);
    function setMode(m) {
        mode = m;
        mImport.classList.toggle('active', m === 'import');
        mApp.classList.toggle('active', m === 'package');
        pickWrap.innerHTML = '';
        pickWrap.appendChild(m === 'import' ? importSelect : appSelect);
    }
    const analyzeBtn = el('button', {
        class: 'btn btn-primary',
        onclick: async () => { await runAnalyze(); },
    }, [icon('shield', 16), el('span', { text: t('sec_analyze_btn') })]);
    const result = el('div', { id: 'sec-result' });
    const imports = await ensureImports();
    importSelect.appendChild(el('option', { value: '', text: t('sec_pick_import') }));
    imports.forEach((i) => importSelect.appendChild(el('option', { value: i.id, text: i.name })));
    if (param.importId)
        importSelect.value = param.importId;
    appSelect.appendChild(el('option', { value: '', text: t('sec_pick_app') }));
    void bridge.call('listApps', { sort: 'name' }).then((res) => {
        (res?.apps ?? []).slice(0, 400).forEach((a) => appSelect.appendChild(el('option', { value: a.packageName, text: `${a.label} (${a.packageName})` })));
    }).catch(() => null);
    setMode(mode);
    root.append(header, disclaimer, modeSeg, pickWrap, analyzeBtn, result);
    async function runAnalyze() {
        result.innerHTML = '';
        result.appendChild(spinner(t('loading')));
        try {
            let report;
            if (mode === 'import') {
                if (!importSelect.value) {
                    result.innerHTML = '';
                    toast(t('sec_pick_import'), 'info');
                    return;
                }
                report = await bridge.call('analyzeImport', { id: importSelect.value });
            }
            else {
                if (!appSelect.value) {
                    result.innerHTML = '';
                    toast(t('sec_pick_app'), 'info');
                    return;
                }
                report = await bridge.call('analyzePackage', { packageName: appSelect.value });
            }
            result.innerHTML = '';
            result.appendChild(reportView(ctx, report));
        }
        catch (e) {
            result.innerHTML = '';
            toast(e instanceof BridgeError ? e.message : t('err_generic'), 'err');
        }
    }
    if (param.importId)
        void runAnalyze();
    void lang;
}
async function ensureImports() {
    if (!state.imports.length) {
        state.imports = await bridge.call('listImports').catch(() => []);
    }
    return state.imports;
}
function gradeChip(ctx, grade) {
    const { t } = ctx;
    const cls = grade === 'critical' ? 'chip-err' : grade === 'high' ? 'chip-warn' : grade === 'medium' ? 'chip-info' : 'chip-ok';
    const label = grade === 'critical' ? t('risk_critical') : grade === 'high' ? t('risk_high') : grade === 'medium' ? t('risk_medium') : t('risk_low');
    return el('span', { class: `chip ${cls}`, text: label });
}
function reportView(ctx, r) {
    const { t, lang } = ctx;
    const insp = r.inspection;
    const wrap = el('div', { class: 'sec-report' });
    // Verdict
    const alerts = [];
    if (r.malformed)
        alerts.push(notice('warn', t('malformed_yes')));
    if (r.downgradeRisk)
        alerts.push(notice('warn', `${t('downgrade_risk')} (${t('delta_downgrade')})`));
    if (r.signatureConflictRisk)
        alerts.push(notice('err', t('conflict_risk')));
    if (r.signatureCheck.certExpired)
        alerts.push(notice('warn', t('cert_expired')));
    const verdict = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('shield', 18), el('span', { text: t('sec_verdict') }), gradeChip(ctx, r.grade)]),
        el('div', { class: 'kv' }, [
            kv(t('common_package'), insp.packageName ?? '—'),
            kv(t('common_version'), `${insp.versionName ?? '—'} (${insp.versionCode ?? '—'})`),
            kv(t('sec_score'), String(r.score)),
            kv('SHA-256', shortHash(insp.sha256, 24)),
            kv(t('common_size'), formatBytes(insp.fileSizeBytes)),
        ]),
        ...alerts,
    ]);
    // Signature
    const certs = insp.signature.certificates;
    const sigCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('key', 18), el('span', { text: t('sec_signature') })]),
        el('div', { class: 'chip-row' }, [
            el('span', { class: `chip ${insp.signature.hasV2OrLaterScheme ? 'chip-ok' : 'chip-neutral'}`, text: t('scheme_v2') }),
            ...(insp.signature.hasV1Scheme ? [el('span', { class: 'chip chip-info', text: t('scheme_v1') })] : []),
            el('span', {
                class: `chip ${r.signatureCheck.matchesInstalled === true ? 'chip-ok' : r.signatureCheck.matchesInstalled === false ? 'chip-err' : 'chip-neutral'}`,
                text: `${t('matches_installed')}: ${r.signatureCheck.matchesInstalled === null ? t('common_unknown') : r.signatureCheck.matchesInstalled ? t('common_yes') : t('common_no')}`,
            }),
        ]),
        ...(certs.length
            ? certs.map((c) => el('div', { class: 'cert-box' }, [
                kv(t('cert_subject'), c.subject),
                kv(t('cert_issuer'), c.issuer),
                kv(t('cert_serial'), c.serialNumberHex),
                kv(t('cert_algorithm'), c.signatureAlgorithm),
                kv(t('cert_validity'), `${formatDate(c.notBeforeMs)} — ${formatDate(c.notAfterMs)}`),
                el('div', { class: 'mono small fingerprint', text: c.sha256Fingerprint }),
            ]))
            : [el('div', { class: 'muted', text: t('signer_unknown') })]),
    ]);
    // Compatibility
    const compatCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('smartphone', 18), el('span', { text: t('sec_compat') })]),
        el('div', { class: 'kv' }, [
            kv(t('min_sdk'), `${insp.minSdk ?? '—'} ${r.compatibility.minSdkOk === null ? '' : r.compatibility.minSdkOk ? '✓' : '✗'}`),
            kv(t('target_sdk'), String(insp.targetSdk ?? '—')),
            kv(t('abis_device'), r.compatibility.deviceAbis.join(', ') || '—'),
            kv(t('abis_package'), r.compatibility.packageAbis.join(', ') || '—'),
        ]),
        ...(r.compatibility.note ? [notice('warn', r.compatibility.note)] : []),
    ]);
    // Permissions
    const permsCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('lock', 18), el('span', { text: t('sec_dangerous') }), gradeChip(ctx, r.grade)]),
        ...(r.dangerousPermissions.length
            ? [el('div', { class: 'perm-list' }, r.dangerousPermissions.map((p) => el('div', { class: 'perm-row' }, [
                    el('span', { class: 'chip chip-warn', text: p.group ?? '—' }),
                    el('span', { class: 'grow', text: permissionLabel(p.permission, lang) }),
                    el('span', { class: 'muted small mono', text: p.permission }),
                ])))]
            : [el('div', { class: 'muted', text: t('common_none') })]),
        ...(r.privilegedPermissions.length
            ? [
                el('div', { class: 'field-label', text: t('sec_privileged') }),
                el('div', { class: 'perm-list' }, r.privilegedPermissions.map((p) => el('div', { class: 'perm-row' }, [
                    icon('alert', 14),
                    el('span', { class: 'grow', text: permissionLabel(p.permission, lang) }),
                    el('span', { class: 'muted small mono', text: p.permission }),
                ]))),
            ]
            : []),
        el('details', { class: 'perm-details' }, [
            el('summary', { text: `${t('sec_all_perms')} (${insp.permissions.length})` }),
            el('div', { class: 'perm-chips' }, insp.permissions.map((p) => el('span', { class: 'chip chip-neutral', title: p, text: permissionLabel(p, lang) }))),
        ]),
    ]);
    // Notes
    const notesCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('info', 18), el('span', { text: t('sec_notes') })]),
        ...(r.notes.length
            ? [el('ul', { class: 'notes-list' }, r.notes.map((n) => el('li', { text: n })))]
            : [el('div', { class: 'muted', text: t('sec_no_notes') })]),
        ...(r.permissionReasons.length
            ? [el('ul', { class: 'notes-list' }, r.permissionReasons.map((n) => el('li', { text: n })))]
            : []),
    ]);
    wrap.append(verdict, sigCard, el('div', { class: 'grid-2' }, [compatCard, notesCard]), permsCard);
    return wrap;
}
function notice(kind, text) {
    const iconName = kind === 'ok' ? 'check' : kind === 'info' ? 'info' : 'alert';
    return el('div', { class: `notice notice-${kind}` }, [icon(iconName, 15), el('span', { text })]);
}
function kv(k, v) {
    return el('div', { class: 'kv-row' }, [
        el('span', { class: 'muted', text: k }),
        el('span', { class: 'kv-val', text: v }),
    ]);
}
