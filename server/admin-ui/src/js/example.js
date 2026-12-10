// ============================================
// Example-page entry point
//
// Loaded only by the two template example pages
// (end partial with charts=true). Pulls in the slim
// panel runtime plus the chart/widget showcase.
// ============================================

import './main.js';

import { initAnalytics1 } from '../components/charts/analytics';
import { initSalesOverview } from '../components/charts/sales-overview';
import { initSummary } from '../components/charts/summary';

import { initMetricsRow } from '../components/widgets/metrics-row/metrics-row.js';
import { initRevenueChart } from '../components/widgets/revenue-chart/revenue-chart.js';
import { initMonthlyGoal } from '../components/widgets/monthly-goal/monthly-goal.js';
import { initUserRetentionChart } from '../components/widgets/user-retention-chart/user-retention-chart.js';
import { initCryptoCharts } from '../components/widgets/crypto';
import { initEcommerceCharts } from './ecommerce-charts.js';

// Dashboard Widgets (Chart.js)
import { initTrafficChart } from '../components/widgets/traffic-chart/traffic-chart.js';
import { initDistributionChart } from '../components/widgets/distribution-chart/distribution-chart.js';
import { initCountryStatsChart } from '../components/widgets/retail-store/country-stats.js';
import { initCrmRevenueChart } from '../components/widgets/crm/crm-revenue.js';
import { initCrmRetentionChart } from '../components/widgets/crm/crm-retention.js';
import { initCrmMapChart } from '../components/widgets/crm/crm-map.js';
import { initInventoryChart } from '../components/widgets/inventory/inventory-chart.js';
import { initRealEstateChart } from '../components/widgets/real-estate/real-estate-chart.js';

function initExampleWidgets() {
    initAnalytics1();
    initSalesOverview();
    initSummary();

    // Dashboard widgets (ApexCharts)
    initMetricsRow();
    initRevenueChart();
    initMonthlyGoal();
    initUserRetentionChart();
    initCryptoCharts();

    // Dashboard widgets (Chart.js) - stagger to prevent simultaneous loading
    initTrafficChart(300);
    initDistributionChart(450);
    initCountryStatsChart(600);
    initCrmRevenueChart(750);
    initCrmRetentionChart(900);
    initCrmMapChart(1050);
    initInventoryChart(1200);
    initRealEstateChart(1350);

    // E-commerce dashboard charts (ApexCharts)
    initEcommerceCharts();
}

document.addEventListener('DOMContentLoaded', initExampleWidgets);
