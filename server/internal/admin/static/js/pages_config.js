import "./main-DsLNlQ60.js";
import { $, a as apiCall, e as escapeHTML } from "./admin-BD4wnv9x.js";

// form fields by type — ids match pages/config.html
const CHECKBOXES = ["emailEnabled", "registrationOpen", "maintenanceMode"];
const NUMBERS = [
    "sessionTTLDays", "maxShareHours", "historyUploadJitter",
    "bulkLocationApiThreshold", "planGracePeriodFallbackSeconds", "requestLogLines",
];
const TEXTS = ["photonURL", "mapTilerToken", "defaultPremiumPlan"];

const prettyName = (key) => key
    .replace(/has([A-Z])/g, "Has $1")
    .replace(/([a-z])([A-Z])/g, "$1 $2")
    .replace(/([A-Z])([A-Z][a-z])/g, "$1 $2")
    .replace(/^./, (c) => c.toUpperCase());

const PLAN_TEMPLATE = {
    planType: "free", groupsLimit: 0, membersLimit: 0, devicesLimit: 0,
    placesLimit: 0, privacyZonesLimit: 0, personalPlacesLimit: 0,
    historyDaysLimit: 0, personalHistoryDaysLimit: 0, paralinoIdsLimit: 0,
    personalDevicesLimit: 0, hasLocationRequests: false, hasOngoingRealtime: false,
    hasBestLocationPerformance: false, hasSharingAlerts: false,
    hasLowBatteryAlerts: false, hasPersonalSpace: false,
};

let plans = [];
let planKeys = [];

function fieldInput(idx, key, value) {
    const cls = "w-full px-3 py-2 bg-muted/50 border border-border rounded-lg text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-primary/20 focus:border-primary";
    if (typeof value === "boolean") {
        return `<label class="flex items-center gap-2 text-sm cursor-pointer">
                <input type="checkbox" data-idx="${idx}" data-key="${key}" ${value ? "checked" : ""}
                    class="w-4 h-4 rounded border-border text-primary focus:ring-primary">
                <span class="${value ? "text-success" : "text-muted-foreground"}">${escapeHTML(prettyName(key).replace(/^Has /, ""))}</span>
            </label>`;
    }
    return `<input type="${typeof value === "number" ? "number" : "text"}" data-idx="${idx}" data-key="${key}" value="${escapeHTML(value)}"
            class="${cls}">`;
}

function renderPlans() {
    $("#plans").innerHTML = plans.map((plan, idx) => `
        <div class="border border-border rounded-xl p-4">
            <div class="flex items-center justify-between mb-3">
                <span class="text-sm font-semibold text-foreground">${escapeHTML(plan.planType || "plan " + (idx + 1))}</span>
                <button type="button" class="rm-plan px-2 py-1 text-xs font-medium rounded-lg bg-destructive/10 text-destructive hover:bg-destructive/20 transition-colors" data-idx="${idx}">
                    <i class="ri-delete-bin-line mr-1"></i>Remove
                </button>
            </div>
            <div class="grid grid-cols-1 sm:grid-cols-3 gap-3 mb-3">
                ${planKeys.filter((k) => typeof plan[k] !== "boolean").map((k) => `
                <div>
                    <label class="block text-xs font-medium text-muted-foreground mb-1">${escapeHTML(prettyName(k))}</label>
                    ${fieldInput(idx, k, plan[k])}
                </div>`).join("")}
            </div>
            <div class="flex flex-wrap gap-x-5 gap-y-2">
                ${planKeys.filter((k) => typeof plan[k] === "boolean").map((k) => fieldInput(idx, k, plan[k])).join("")}
            </div>
        </div>`).join("") || '<p class="text-sm text-muted-foreground">No plans. Click "Add plan" to create one.</p>';
}

function bindPlans() {
    $("#plans").addEventListener("input", (e) => {
        const target = e.target;
        if (!target.dataset.key) return;
        const plan = plans[+target.dataset.idx];
        if (plan) {
            plan[target.dataset.key] = target.type === "checkbox"
                ? target.checked
                : target.type === "number" ? parseInt(target.value, 10) || 0 : target.value;
            if (target.dataset.key === "planType") {
                const card = target.closest(".border");
                const title = card && card.querySelector(".font-semibold");
                if (title) title.textContent = plan.planType || "plan";
            }
        }
    });
    $("#plans").addEventListener("click", (e) => {
        const rm = e.target.closest(".rm-plan");
        if (rm) { plans.splice(+rm.dataset.idx, 1); renderPlans(); }
    });
    $("#add-plan").addEventListener("click", () => {
        const fresh = {};
        for (const k of planKeys) fresh[k] = typeof PLAN_TEMPLATE[k] === "boolean" ? false : typeof PLAN_TEMPLATE[k] === "number" ? 0 : "";
        plans.push(Object.keys(fresh).length ? fresh : { ...PLAN_TEMPLATE });
        renderPlans();
    });
}

async function load() {
    const cfg = await apiCall("/config");
    for (const k of CHECKBOXES) $("#" + k).checked = !!cfg[k];
    for (const k of NUMBERS) $("#" + k).value = cfg[k] ?? 0;
    for (const k of TEXTS) $("#" + k).value = cfg[k] ?? "";
    plans = cfg.plans && cfg.plans.length ? cfg.plans : [{ ...PLAN_TEMPLATE }];
    planKeys = Object.keys(plans[0]);
    renderPlans();
}

$("#form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const body = {};
    for (const k of CHECKBOXES) body[k] = $("#" + k).checked;
    for (const k of NUMBERS) body[k] = parseInt($("#" + k).value, 10) || 0;
    for (const k of TEXTS) body[k] = $("#" + k).value;
    body.plans = plans;
    try {
        await apiCall("/config", { body });
        $("#saved").textContent = "Saved at " + new Date().toLocaleTimeString();
        window.toast?.success?.("Config saved");
    } catch (err) {
        window.toast?.error?.("Save failed: " + err.message);
    }
});

bindPlans();
load();

document.addEventListener("page:show", (e) => {
    if (e.detail && e.detail.path === "/admin/pages/config.html") { load(); }
});
