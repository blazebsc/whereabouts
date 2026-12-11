// ============================================
// Panel Router — swap #content without a reload.
//
// Unlike a naive SPA router this one WAITS for the
// target page's module chunk to load: freshly-loaded
// chunks run their own init against the swapped DOM;
// already-cached chunks are re-driven by the page:show
// event (their top-level init ran once and must not
// double-bind). Session expiry mid-nav falls through
// to a real login redirect.
// ============================================

const seen = new Set(
    [...document.querySelectorAll('script[type=module][src]')].map((s) => new URL(s.src, location.origin).href)
);

function linkTarget(a) {
    if (!a || a.target === '_blank' || a.hasAttribute('download')) return null;
    if (a.getAttribute('href') === '#') return null;
    const url = new URL(a.href, location.origin);
    if (url.origin !== location.origin) return null;
    if (!url.pathname.startsWith('/admin') && url.pathname !== '/') return null;
    return url;
}

async function navigate(url, push = true) {
    let res;
    try {
        res = await fetch(url);
    } catch {
        location.href = url; // network trouble: fall back to a real load
        return;
    }
    // Session expired mid-navigation: the static gate 302'd to login.
    if (res.redirected && res.url.includes('/admin/login.html')) {
        location.href = res.url;
        return;
    }
    if (!res.ok) {
        location.href = url;
        return;
    }
    const doc = new DOMParser().parseFromString(await res.text(), 'text/html');
    const fresh = doc.querySelector('#content');
    const cur = document.querySelector('#content');
    if (!fresh || !cur) {
        location.href = url; // unexpected shape: real load
        return;
    }

    cur.innerHTML = fresh.innerHTML;
    document.title = doc.title;
    if (push) history.pushState({}, '', url);
    // URL changed (or popstate already changed it): let chrome like the
    // sidebar re-render its active state. Fires on every navigation —
    // unlike page:show below, which is reserved for cached-chunk revisits
    // so freshly loaded page modules don't init twice.
    document.dispatchEvent(new CustomEvent('panel:navigated'));
    window.scrollTo(0, 0);

    // Load module chunks the new page needs; only re-visit pages
    // (everything already cached) get the page:show re-init event.
    let added = 0;
    const waits = [];
    doc.querySelectorAll('script[type=module][src]').forEach((s) => {
        const src = new URL(s.getAttribute('src'), location.origin).href;
        if (seen.has(src)) return;
        seen.add(src);
        added++;
        const el = document.createElement('script');
        el.type = 'module';
        el.src = src;
        waits.push(new Promise((r) => { el.onload = r; el.onerror = r; }));
        document.body.appendChild(el);
    });
    if (waits.length) await Promise.all(waits);
    if (!added) {
        // Only cached-chunk re-visits get the event; freshly-loaded chunks
        // already ran their init. Modules compare detail.path so only the
        // current page's init runs.
        document.dispatchEvent(new CustomEvent('page:show', { detail: { path: location.pathname } }));
    }
}

export function initRouter() {
    document.addEventListener('click', (e) => {
        if (e.metaKey || e.ctrlKey || e.shiftKey || e.altKey || e.button !== 0) return;
        const a = e.target.closest('a');
        if (!a) return;
        const url = linkTarget(a);
        if (!url) return;
        e.preventDefault();
        navigate(url.href);
    });

    window.addEventListener('popstate', () => navigate(location.href, false));
}
