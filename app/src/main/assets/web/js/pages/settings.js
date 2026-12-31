import { bridge } from '../bridge';
import { state } from '../state';
import { el, icon, spinner, toast } from '../ui';
export async function renderSettings(ctx) {
    const { root, t } = ctx;
    root.appendChild(spinner(t('loading')));
    const settings = await bridge.call('getSettings').catch(() => state.settings);
    root.innerHTML = '';
    if (!settings) {
        root.appendChild(el('div', { class: 'muted', text: t('err_generic') }));
        return;
    }
    const header = el('div', { class: 'page-head' }, [
        el('h1', { text: t('settings_title') }),
        el('p', { class: 'page-sub muted', text: t('settings_subtitle') }),
    ]);
    async function patch(p) {
        const next = await bridge.call('setSettings', p);
        state.settings = next;
        toast(t('set_saved'));
        // Language/theme changes are applied by main via event; refresh here too.
        window.dispatchEvent(new CustomEvent('kimia:settings', { detail: next }));
    }
    const langSelect = el('select', {
        class: 'select wide', value: settings.language,
        onchange: () => patch({ language: langSelect.value }),
    }, [
        el('option', { value: 'system', text: t('lang_system') }),
        el('option', { value: 'fa', text: t('lang_fa') }),
        el('option', { value: 'en', text: t('lang_en') }),
    ]);
    const themeSelect = el('select', {
        class: 'select wide', value: settings.theme,
        onchange: () => patch({ theme: themeSelect.value }),
    }, [
        el('option', { value: 'system', text: t('theme_system') }),
        el('option', { value: 'dark', text: t('theme_dark') }),
        el('option', { value: 'light', text: t('theme_light') }),
    ]);
    const engineSelect = el('select', {
        class: 'select wide', value: settings.engineMode,
        onchange: () => patch({ engineMode: engineSelect.value }),
    }, [
        el('option', { value: 'auto', text: `${t('mode_auto')} — ${t('mode_auto_desc')}` }),
        el('option', { value: 'root', text: `${t('mode_root')} — ${t('mode_root_desc')}` }),
        el('option', { value: 'standard', text: `${t('mode_standard')} — ${t('mode_standard_desc')}` }),
    ]);
    const appearanceCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('eye', 18), el('span', { text: t('settings_title') })]),
        field(t('set_language'), langSelect),
        field(t('set_theme'), themeSelect),
    ]);
    const installCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('download', 18), el('span', { text: t('sheet_install_title') })]),
        field(t('set_engine'), engineSelect),
        switchRow(t('set_confirm_install'), t('set_confirm_install_desc'), settings.confirmBeforeInstall, (v) => patch({ confirmBeforeInstall: v })),
        switchRow(t('set_allow_downgrade'), '', settings.allowDowngradeDefault, (v) => patch({ allowDowngradeDefault: v })),
        switchRow(t('set_grant_all'), '', settings.grantAllDefault, (v) => patch({ grantAllDefault: v })),
        switchRow(t('set_keep_history'), '', settings.keepHistory, (v) => patch({ keepHistory: v })),
    ]);
    const boot = state.bootstrap;
    const aboutCard = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [icon('info', 18), el('span', { text: t('set_about') })]),
        el('div', { class: 'kv' }, [
            kv(t('app_title'), ''),
            ...(boot ? [
                kv(t('about_version'), boot.app.versionName ?? '—'),
                kv(t('about_package'), boot.app.packageName),
                kv(t('about_sdk'), String(boot.device.sdkInt)),
            ] : []),
        ]),
        el('p', { class: 'muted small', text: t('about_fonts') }),
    ]);
    root.append(header, appearanceCard, installCard, aboutCard);
}
function field(label, control) {
    return el('div', { class: 'field' }, [
        el('label', { class: 'field-label', text: label }),
        control,
    ]);
}
function kv(k, v) {
    return el('div', { class: 'kv-row' }, [
        el('span', { class: 'muted', text: k }),
        el('span', { class: 'kv-val', text: v }),
    ]);
}
function switchRow(label, desc, checked, onChange) {
    const input = el('input', {
        type: 'checkbox', class: 'switch-input', checked,
        onchange: () => onChange(input.checked),
    });
    return el('label', { class: 'switch-row' }, [
        el('span', { class: 'switch-text' }, [
            el('span', { text: label }),
            ...(desc ? [el('span', { class: 'muted small block', text: desc })] : []),
        ]),
        el('span', { class: 'switch' }, [input, el('span', { class: 'switch-track' })]),
    ]);
}
