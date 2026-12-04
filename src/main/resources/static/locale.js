const uiStorageKey = 'race-logger.language';
const uiBindings = new WeakMap();
const uiAttributeBindings = [];
const uiNumberFormats = new Map();
let uiLanguage = initialUiLanguage();

function initialUiLanguage() {
    try {
        const saved = window.localStorage.getItem(uiStorageKey);
        if (saved === 'en' || saved === 'ru') return saved;
    } catch {
        // Private windows or blocked storage can still choose a language for this tab.
    }
    for (const tag of navigator.languages?.length ? navigator.languages : [navigator.language]) {
        const language = tag?.split('-')[0].toLowerCase();
        if (language === 'ru' || language === 'en') return language;
    }
    return 'en';
}

function uiLocale() {
    return uiLanguage;
}

function uiText(source, params) {
    const template = uiLanguage === 'ru' ? uiRussian[source] ?? source : source;
    if (!params) return template;
    const values = typeof params === 'function' ? params() : params;
    return template.replace(/\{(\w+)\}/g, (placeholder, key) =>
        Object.hasOwn(values, key) ? String(values[key]) : placeholder);
}

function uiNumber(value, digits = 1) {
    if (!Number.isFinite(value)) return '—';
    const key = uiLanguage + digits;
    if (!uiNumberFormats.has(key)) {
        uiNumberFormats.set(key, new Intl.NumberFormat(uiLanguage, {
            minimumFractionDigits: digits, maximumFractionDigits: digits, useGrouping: false
        }));
    }
    return uiNumberFormats.get(key).format(value);
}

// Weak keys allow old history rows to be collected. Only connected elements are refreshed on a switch.
function uiSetText(element, source, params) {
    const text = uiText(source, params);
    if (!uiBindings.has(element)) element.setAttribute('data-ui-bound', '');
    uiBindings.set(element, {source, params, text});
    if (element.textContent !== text) element.textContent = text;
}

function applyUiLanguage() {
    document.documentElement.lang = uiLanguage;
    document.getElementById('interfaceLanguage').value = uiLanguage;
    for (const element of document.querySelectorAll('[data-ui-bound]')) {
        const binding = uiBindings.get(element);
        // A caller may have cleared a transient notice since it was bound.
        if (binding && element.textContent === binding.text) uiSetText(element, binding.source, binding.params);
    }
    for (const {element, attribute, source} of uiAttributeBindings) {
        element.setAttribute(attribute, uiText(source));
    }
}

for (const element of document.querySelectorAll('[data-ui]')) {
    uiSetText(element, element.textContent);
}
for (const attribute of ['placeholder', 'aria-label']) {
    for (const element of document.querySelectorAll('[data-ui-' + attribute + ']')) {
        uiAttributeBindings.push({element, attribute, source: element.getAttribute(attribute)});
    }
}
applyUiLanguage();

document.getElementById('interfaceLanguage').onchange = event => {
    const selected = event.target.value;
    if (selected !== 'en' && selected !== 'ru') return;
    uiLanguage = selected;
    try {
        window.localStorage.setItem(uiStorageKey, selected);
    } catch {
        // Keep the selection for this tab when persistence is unavailable.
    }
    applyUiLanguage();
    window.dispatchEvent(new Event('race-logger-languagechange'));
};
