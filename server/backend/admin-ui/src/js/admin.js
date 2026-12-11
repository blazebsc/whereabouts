// ============================================
// Shared helpers for the Paralino admin pages.
// Every page imports from here; all data comes
// from the JSON API under /admin/api.
// ============================================

// Fetch an admin API endpoint. On 401, bounce to the login page.
export async function api(path, opts = {}) {
    const init = { method: opts.method || (opts.body ? 'POST' : 'GET') };
    if (opts.body !== undefined) {
        init.headers = { 'Content-Type': 'application/json' };
        init.body = JSON.stringify(opts.body);
    }
    const res = await fetch('/admin/api' + path, init);
    if (res.status === 401) {
        location.href = '/admin/login.html';
        throw new Error('unauthorized');
    }
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || ('HTTP ' + res.status));
    return data;
}

export const $ = (sel) => document.querySelector(sel);

// Escape user-controlled strings before inserting into HTML.
export function esc(v) {
    return String(v ?? '').replace(/[&<>"']/g, (c) => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
    }[c]));
}

// Short, readable timestamp: "2026-12-11 07:58".
export function fmtDate(v) {
    if (!v) return '—';
    return String(v).replace('T', ' ').slice(0, 16);
}

export function fmtBytes(n) {
    if (n > 1 << 20) return (n / (1 << 20)).toFixed(1) + ' MB';
    if (n > 1 << 10) return (n / (1 << 10)).toFixed(1) + ' KB';
    return n + ' B';
}

// Monospace-truncated cell value for ids.
export const mono = (v) => `<span class="font-mono text-xs">${esc(v)}</span>`;

// Confirm + run a destructive POST, then report the result as a toast.
export async function confirmPost(path, body, what, after) {
    if (!confirm('Really ' + what + '? This cannot be undone.')) return;
    try {
        const out = await api(path, { body });
        window.toast?.success?.(what + ': done');
        if (after) after(out);
    } catch (e) {
        window.toast?.error?.(what + ' failed: ' + e.message);
    }
}
