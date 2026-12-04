// This script runs before the stylesheets so a saved night theme is visible from the first paint.
(() => {
    'use strict';
    const key = 'race-logger.theme';
    const system = window.matchMedia('(prefers-color-scheme: dark)');
    const root = document.documentElement;
    let preference = 'auto';
    let choices = [];

    function apply(value) {
        preference = value === 'light' || value === 'dark' ? value : 'auto';
        for (const radio of choices) radio.checked = radio.value === preference;
        const resolved = preference === 'auto' ? (system.matches ? 'dark' : 'light') : preference;
        if (root.dataset.theme === resolved) return;
        root.dataset.theme = resolved;
        window.dispatchEvent(new Event('race-theme-change'));
    }

    try {
        preference = window.localStorage.getItem(key);
    } catch {
        // The switch also works when storage is blocked.
    }
    apply(preference);
    system.addEventListener('change', () => apply(preference));
    window.addEventListener('storage', event => {
        if (event.key === key || event.key === null) apply(event.newValue);
    });
    document.addEventListener('DOMContentLoaded', () => {
        const controls = document.getElementById('themeSwitch');
        choices = controls.querySelectorAll('input[type="radio"]');
        apply(preference);
        controls.addEventListener('change', event => {
            apply(event.target.value);
            try {
                window.localStorage.setItem(key, preference);
            } catch {
                // Keep the selection for this tab.
            }
        });
    }, {once: true});
})();
