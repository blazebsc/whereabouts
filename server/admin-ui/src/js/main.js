// ============================================
// Main Application Entry Point (slim)
//
// Panel pages get only the layout runtime: navbar,
// sidebar, and small UI primitives. Charts and data
// widgets live in example.js, loaded only by the two
// template example pages. No SPA router — every
// navigation is a real page load, so each page's own
// script chunk always runs.
// ============================================

// Styles
import '../styles/tailwind.css';
import '../styles/global.scss';

// Widgets
import { initNavbar } from '../components/widgets/navbar';
import { initSidebar } from '../components/widgets/sidebar';

// SPA navigation (see router.js for the load-order contract)
import { initRouter } from '../components/layout/router';

// UI Components
import { initAccordion } from '../components/ui/accordion';
import { initCheckbox } from '../components/ui/checkbox';
import { initCollapse } from '../components/ui/collapse';
import { initDropdown } from '../components/ui/dropdown/dropdown.js';
import { initModal } from '../components/ui/modal/modal.js';
import { initTabs } from '../components/ui/tabs/tabs.js';
import { initDrawer } from '../components/ui/drawer/drawer.js';
import '../components/ui/toast/toast.js';
import '../components/ui/alert';

function initComponents() {
    initNavbar();
    initSidebar();
    initAccordion();
    initCheckbox();
    initCollapse();
    initDropdown();
    initModal();
    initTabs();
    initDrawer();
}

document.addEventListener('DOMContentLoaded', () => {
    initComponents();
    initRouter();

    // Logout: clear the admin cookie server-side, then land on login.
    document.addEventListener('click', async (e) => {
        if (!e.target.closest('#admin-logout')) return;
        try { await fetch('/admin/logout', { method: 'POST' }); } catch { /* ignore */ }
        location.href = '/admin/login.html';
    });

    // Show app after CSS/JS fully loaded
    window.addEventListener('load', () => {
        document.body.classList.add('loaded');
    });

    // Fallback if load already fired
    if (document.readyState === 'complete') {
        document.body.classList.add('loaded');
    }
});
