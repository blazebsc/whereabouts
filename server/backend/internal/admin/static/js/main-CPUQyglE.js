(function(){const n=document.createElement("link").relList;if(n&&n.supports&&n.supports("modulepreload"))return;for(const i of document.querySelectorAll('link[rel="modulepreload"]'))o(i);new MutationObserver(i=>{for(const s of i)if(s.type==="childList")for(const r of s.addedNodes)r.tagName==="LINK"&&r.rel==="modulepreload"&&o(r)}).observe(document,{childList:!0,subtree:!0});function t(i){const s={};return i.integrity&&(s.integrity=i.integrity),i.referrerPolicy&&(s.referrerPolicy=i.referrerPolicy),i.crossOrigin==="use-credentials"?s.credentials="include":i.crossOrigin==="anonymous"?s.credentials="omit":s.credentials="same-origin",s}function o(i){if(i.ep)return;i.ep=!0;const s=t(i);fetch(i.href,s)}})();function W(){N(),R()}function N(){const e=document.getElementById("user-avatar-btn"),n=document.getElementById("user-dropdown");!e||!n||(e.addEventListener("click",t=>{t.stopPropagation(),n.classList.toggle("hidden")}),document.addEventListener("click",t=>{const o=document.getElementById("user-dropdown-container");o&&!o.contains(t.target)&&n.classList.add("hidden")}),document.addEventListener("keydown",t=>{t.key==="Escape"&&n.classList.add("hidden")}))}function R(){const e=document.getElementById("theme-toggle-btn"),n=document.getElementById("theme-dropdown"),t=document.querySelectorAll(".theme-color-btn"),o=document.querySelectorAll(".theme-mode-btn");!e||!n||(U(),e.addEventListener("click",i=>{i.stopPropagation(),n.classList.toggle("hidden");const s=document.getElementById("user-dropdown");s&&s.classList.add("hidden")}),document.addEventListener("click",i=>{const s=document.getElementById("theme-dropdown-container");s&&!s.contains(i.target)&&n.classList.add("hidden")}),document.addEventListener("keydown",i=>{i.key==="Escape"&&n.classList.add("hidden")}),t.forEach(i=>{i.addEventListener("click",()=>{const s=i.dataset.theme;$(s),T(s)})}),o.forEach(i=>{i.addEventListener("click",()=>{const s=i.dataset.mode;H(s),D(s)})}))}function U(){const e=localStorage.getItem("cleopatra-theme")||"neutral",n=localStorage.getItem("cleopatra-mode")||"light";$(e),H(n),T(e),D(n)}function $(e){document.documentElement.setAttribute("data-theme",e),localStorage.setItem("cleopatra-theme",e)}function H(e){e==="dark"?document.documentElement.classList.add("dark"):document.documentElement.classList.remove("dark"),localStorage.setItem("cleopatra-mode",e)}function T(e){document.querySelectorAll(".theme-color-btn").forEach(t=>{t.dataset.theme===e?(t.classList.remove("ring-transparent"),t.classList.add("ring-gray-900")):(t.classList.remove("ring-gray-900"),t.classList.add("ring-transparent"))})}function D(e){document.querySelectorAll(".theme-mode-btn").forEach(t=>{t.dataset.mode===e?(t.classList.add("bg-gray-100","text-gray-900","border-gray-300"),t.classList.remove("text-gray-600","border-gray-200")):(t.classList.remove("bg-gray-100","text-gray-900","border-gray-300"),t.classList.add("text-gray-600","border-gray-200"))})}const K=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-layout-dashboard"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <rect width="7" height="9" x="3" y="3" rx="1" />
  <rect width="7" height="5" x="14" y="3" rx="1" />
  <rect width="7" height="9" x="14" y="12" rx="1" />
  <rect width="7" height="5" x="3" y="16" rx="1" />
</svg>
`,F=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-gauge"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="m12 14 4-4" />
  <path d="M3.34 19a10 10 0 1 1 17.32 0" />
</svg>
`,_=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-bar-chart-3"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M3 3v16a2 2 0 0 0 2 2h16" />
  <path d="M18 17V9" />
  <path d="M13 17V5" />
  <path d="M8 17v-3" />
</svg>
`,G=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-shopping-cart"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <circle cx="8" cy="21" r="1" />
  <circle cx="19" cy="21" r="1" />
  <path d="M2.05 2.05h2l2.66 12.42a2 2 0 0 0 2 1.58h9.78a2 2 0 0 0 1.95-1.57l1.65-7.43H5.12" />
</svg>
`,X=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-bitcoin"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M11.767 19.089c4.924.868 6.14-6.025 1.216-6.894m-1.216 6.894L5.86 18.047m5.908 1.042-.347 1.97m1.563-8.864c4.924.869 6.14-6.025 1.215-6.893m-1.215 6.893-3.94-.694m5.155-6.2L8.29 4.26m5.908 1.042.348-1.97M7.48 20.364l3.126-17.727" />
</svg>
`,Z=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-mail"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="m22 7-8.991 5.727a2 2 0 0 1-2.009 0L2 7" />
  <rect x="2" y="4" width="20" height="16" rx="2" />
</svg>
`,J=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-calendar"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M8 2v4" />
  <path d="M16 2v4" />
  <rect width="18" height="18" x="3" y="4" rx="2" />
  <path d="M3 10h18" />
</svg>
`,Q=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-bot"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M12 8V4H8" />
  <rect width="16" height="12" x="4" y="8" rx="2" />
  <path d="M2 14h2" />
  <path d="M20 14h2" />
  <path d="M15 13v2" />
  <path d="M9 13v2" />
</svg>
`,Y=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-users"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
  <path d="M16 3.128a4 4 0 0 1 0 7.744" />
  <path d="M22 21v-2a4 4 0 0 0-3-3.87" />
  <circle cx="9" cy="7" r="4" />
</svg>
`,ee=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-check-square"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M21 10.656V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h12.344" />
  <path d="m9 11 3 3L22 4" />
</svg>
`,ne=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-store"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M15 21v-5a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v5" />
  <path d="M17.774 10.31a1.12 1.12 0 0 0-1.549 0 2.5 2.5 0 0 1-3.451 0 1.12 1.12 0 0 0-1.548 0 2.5 2.5 0 0 1-3.452 0 1.12 1.12 0 0 0-1.549 0 2.5 2.5 0 0 1-3.77-3.248l2.889-4.184A2 2 0 0 1 7 2h10a2 2 0 0 1 1.653.873l2.895 4.192a2.5 2.5 0 0 1-3.774 3.244" />
  <path d="M4 10.95V19a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8.05" />
</svg>
`,te=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-contact"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M16 2v2" />
  <path d="M7 22v-2a2 2 0 0 1 2-2h6a2 2 0 0 1 2 2v2" />
  <path d="M8 2v2" />
  <circle cx="12" cy="11" r="3" />
  <rect x="3" y="4" width="18" height="18" rx="2" />
</svg>
`,oe=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-package"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M11 21.73a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73z" />
  <path d="M12 22V12" />
  <polyline points="3.29 7 12 12 20.71 7" />
  <path d="m7.5 4.27 9 5.15" />
</svg>
`,ie=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-home"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8" />
  <path d="M3 10a2 2 0 0 1 .709-1.528l7-6a2 2 0 0 1 2.582 0l7 6A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" />
</svg>
`,se=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-file"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z" />
  <path d="M14 2v5a1 1 0 0 0 1 1h5" />
</svg>
`,re=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-layers"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83z" />
  <path d="M2 12a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 12" />
  <path d="M2 17a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 17" />
</svg>
`,ce=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-chevrons-up-down"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="m7 15 5 5 5-5" />
  <path d="m7 9 5-5 5 5" />
</svg>
`,le=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-alert-triangle"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3" />
  <path d="M12 9v4" />
  <path d="M12 17h.01" />
</svg>
`,ae=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-user"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M19 21v-2a4 4 0 0 0-4-4H9a4 4 0 0 0-4 4v2" />
  <circle cx="12" cy="7" r="4" />
</svg>
`,de=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-badge"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M3.85 8.62a4 4 0 0 1 4.78-4.77 4 4 0 0 1 6.74 0 4 4 0 0 1 4.78 4.78 4 4 0 0 1 0 6.74 4 4 0 0 1-4.77 4.78 4 4 0 0 1-6.75 0 4 4 0 0 1-4.78-4.77 4 4 0 0 1 0-6.76Z" />
</svg>
`,ue=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-navigation"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <polygon points="3 11 22 2 13 21 11 13 3 11" />
</svg>
`,he=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-mouse-pointer-click"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M14 4.1 12 6" />
  <path d="m5.1 8-2.9-.8" />
  <path d="m6 12-1.9 2" />
  <path d="M7.2 2.2 8 5.1" />
  <path d="M9.037 9.69a.498.498 0 0 1 .653-.653l11 4.5a.5.5 0 0 1-.074.949l-4.349 1.041a1 1 0 0 0-.74.739l-1.04 4.35a.5.5 0 0 1-.95.074z" />
</svg>
`,pe=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-credit-card"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <rect width="20" height="14" x="2" y="5" rx="2" />
  <line x1="2" x2="22" y1="10" y2="10" />
</svg>
`,we=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-panel-top-close"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <rect width="18" height="18" x="3" y="3" rx="2" />
  <path d="M3 9h18" />
  <path d="m9 16 3-3 3 3" />
</svg>
`,ge=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-list"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M3 5h.01" />
  <path d="M3 12h.01" />
  <path d="M3 19h.01" />
  <path d="M8 5h13" />
  <path d="M8 12h13" />
  <path d="M8 19h13" />
</svg>
`,ve=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-skip-forward"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M21 4v16" />
  <path d="M6.029 4.285A2 2 0 0 0 3 6v12a2 2 0 0 0 3.029 1.715l9.997-5.998a2 2 0 0 0 .003-3.432z" />
</svg>
`,me=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-loader"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M12 2v4" />
  <path d="m16.2 7.8 2.9-2.9" />
  <path d="M18 12h4" />
  <path d="m16.2 16.2 2.9 2.9" />
  <path d="M12 18v4" />
  <path d="m4.9 19.1 2.9-2.9" />
  <path d="M2 12h4" />
  <path d="m4.9 4.9 2.9 2.9" />
</svg>
`,fe=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-square-stack"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M4 10c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h4c1.1 0 2 .9 2 2" />
  <path d="M10 16c-1.1 0-2-.9-2-2v-4c0-1.1.9-2 2-2h4c1.1 0 2 .9 2 2" />
  <rect width="8" height="8" x="14" y="14" rx="2" />
</svg>
`,ke=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-message-circle"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M2.992 16.342a2 2 0 0 1 .094 1.167l-1.065 3.29a1 1 0 0 0 1.236 1.168l3.413-.998a2 2 0 0 1 1.099.092 10 10 0 1 0-4.777-4.719" />
</svg>
`,xe=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-file-text"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z" />
  <path d="M14 2v5a1 1 0 0 0 1 1h5" />
  <path d="M10 9H8" />
  <path d="M16 13H8" />
  <path d="M16 17H8" />
</svg>
`,ye=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-text-cursor-input"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M12 20h-1a2 2 0 0 1-2-2 2 2 0 0 1-2 2H6" />
  <path d="M13 8h7a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2h-7" />
  <path d="M5 16H4a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2h1" />
  <path d="M6 4h1a2 2 0 0 1 2 2 2 2 0 0 1 2-2h1" />
  <path d="M9 6v12" />
</svg>
`,be=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-shield-check"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z" />
  <path d="m9 12 2 2 4-4" />
</svg>
`,Le=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-type"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M12 4v16" />
  <path d="M4 7V5a1 1 0 0 1 1-1h14a1 1 0 0 1 1 1v2" />
  <path d="M9 20h6" />
</svg>
`,Ce=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-heading"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M6 12h12" />
  <path d="M6 20V4" />
  <path d="M18 20V4" />
</svg>
`,Se=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-table"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M12 3v18" />
  <rect width="18" height="18" x="3" y="3" rx="2" />
  <path d="M3 9h18" />
  <path d="M3 15h18" />
</svg>
`,Me=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-code"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="m16 18 6-6-6-6" />
  <path d="m8 6-6 6 6 6" />
</svg>
`,Ee=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-app-window"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <rect x="2" y="4" width="20" height="16" rx="2" />
  <path d="M10 4v4" />
  <path d="M2 8h20" />
  <path d="M6 4v4" />
</svg>
`,Ae=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-info"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <circle cx="12" cy="12" r="10" />
  <path d="M12 16v-4" />
  <path d="M12 8h.01" />
</svg>
`,Ie=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-palette"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M12 22a1 1 0 0 1 0-20 10 9 0 0 1 10 9 5 5 0 0 1-5 5h-2.25a1.75 1.75 0 0 0-1.4 2.8l.3.4a1.75 1.75 0 0 1-1.4 2.8z" />
  <circle cx="13.5" cy="6.5" r=".5" fill="currentColor" />
  <circle cx="17.5" cy="10.5" r=".5" fill="currentColor" />
  <circle cx="6.5" cy="12.5" r=".5" fill="currentColor" />
  <circle cx="8.5" cy="7.5" r=".5" fill="currentColor" />
</svg>
`,Be=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-plus"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M5 12h14" />
  <path d="M12 5v14" />
</svg>
`,qe=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-file-x"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z" />
  <path d="M14 2v5a1 1 0 0 0 1 1h5" />
  <path d="m14.5 12.5-5 5" />
  <path d="m9.5 12.5 5 5" />
</svg>
`,je=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-server-crash"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M6 10H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2h-2" />
  <path d="M6 14H4a2 2 0 0 0-2 2v4a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-4a2 2 0 0 0-2-2h-2" />
  <path d="M6 6h.01" />
  <path d="M6 18h.01" />
  <path d="m13 6-4 6h6l-4 6" />
</svg>
`,$e=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-lock"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <rect width="18" height="11" x="3" y="11" rx="2" ry="2" />
  <path d="M7 11V7a5 5 0 0 1 10 0v4" />
</svg>
`,He=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-wrench"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.106-3.105c.32-.322.863-.22.983.218a6 6 0 0 1-8.259 7.057l-7.91 7.91a1 1 0 0 1-2.999-3l7.91-7.91a6 6 0 0 1 7.057-8.259c.438.12.54.662.219.984z" />
</svg>
`,Te=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-shield"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z" />
</svg>
`,De=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-log-in"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="m10 17 5-5-5-5" />
  <path d="M15 12H3" />
  <path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4" />
</svg>
`,Oe=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-user-plus"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
  <circle cx="9" cy="7" r="4" />
  <line x1="19" x2="19" y1="8" y2="14" />
  <line x1="22" x2="16" y1="11" y2="11" />
</svg>
`,Ve=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-key"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="m15.5 7.5 2.3 2.3a1 1 0 0 0 1.4 0l2.1-2.1a1 1 0 0 0 0-1.4L19 4" />
  <path d="m21 2-9.6 9.6" />
  <circle cx="7.5" cy="15.5" r="5.5" />
</svg>
`,Pe=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-clock"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M12 6v6l4 2" />
  <circle cx="12" cy="12" r="10" />
</svg>
`,ze=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-inbox"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <polyline points="22 12 16 12 14 15 10 15 8 12 2 12" />
  <path d="M5.45 5.11 2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z" />
</svg>
`,We=`<!-- @license lucide-static v0.563.0 - ISC -->
<svg
  class="lucide lucide-check-circle"
  xmlns="http://www.w3.org/2000/svg"
  width="24"
  height="24"
  viewBox="0 0 24 24"
  fill="none"
  stroke="currentColor"
  stroke-width="2"
  stroke-linecap="round"
  stroke-linejoin="round"
>
  <path d="M21.801 10A10 10 0 1 1 17 3.335" />
  <path d="m9 11 3 3L22 4" />
</svg>
`,Ne={"layout-dashboard":K,gauge:F,"bar-chart-3":_,"shopping-cart":G,bitcoin:X,mail:Z,calendar:J,bot:Q,users:Y,"check-square":ee,store:ne,contact:te,package:oe,home:ie,file:se,layers:re,"chevrons-up-down":ce,"alert-triangle":le,user:ae,badge:de,navigation:ue,"mouse-pointer-click":he,"credit-card":pe,"panel-top-close":we,list:ge,"skip-forward":ve,loader:me,"square-stack":fe,"message-circle":ke,"file-text":xe,"text-cursor-input":ye,"shield-check":be,type:Le,heading:Ce,table:Se,code:Me,"app-window":Ee,info:Ae,palette:Ie,plus:Be,"file-x":qe,"server-crash":je,lock:$e,wrench:He,shield:Te,"log-in":De,"user-plus":Oe,key:Ve,clock:Pe,inbox:ze,"check-circle":We};function h(e,n=""){const t=Ne[e];return t?t.replace("<svg",`<svg class="${n}"`).replace(/width="24"/g,"").replace(/height="24"/g,""):(console.warn(`Lucide icon "${e}" not found`),"")}function v(e){const n="/admin/",t=e.startsWith("/")?e.slice(1):e;return n+t}const Re=[{type:"menu",id:"server",label:"Server",icon:"server-crash",children:[{id:"overview",label:"Overview",href:"/",icon:"gauge"},{id:"users",label:"Users",href:"/pages/users.html",icon:"users"},{id:"groups",label:"Groups",href:"/pages/groups.html",icon:"contact"},{id:"sessions",label:"Sessions",href:"/pages/sessions.html",icon:"app-window"},{id:"shares",label:"Shares",href:"/pages/shares.html",icon:"navigation"},{id:"push",label:"Push Log",href:"/pages/push.html",icon:"inbox"},{id:"config",label:"Server Config",href:"/pages/config.html",icon:"layers"},{id:"maintenance",label:"Maintenance",href:"/pages/maintenance.html",icon:"wrench"},{id:"audit",label:"Audit Log",href:"/pages/audit.html",icon:"file-text"}]}];let p=!1,m=!1;function f(){const e=document.getElementById("sidebar"),n=document.getElementById("sidebar-toggle"),t=document.getElementById("mobile-menu-toggle"),o=document.getElementById("sidebar-overlay");e&&(O(e),n&&n.addEventListener("click",Ze),t&&t.addEventListener("click",Je),o&&o.addEventListener("click",A),window.addEventListener("resize",Qe))}function k(e){const n=window.location.pathname,t=v(e);return t===n||n.endsWith("/index.html")&&t===n.replace("/index.html","/")||t.endsWith("/")&&n===t+"index.html"}function O(e){let n='<nav class="sidebar-nav py-5">';Re.forEach(t=>{t.type==="category"?n+=Ue(t):t.type==="menu"?n+=Ke(t):t.type==="link"&&(n+=Fe(t))}),n+="</nav>",e.innerHTML=n,Ge(e),_e(e)}document.addEventListener("panel:navigated",()=>{const e=document.getElementById("sidebar");e&&O(e)});function Ue(e){return`
        <div class="category-label px-6 py-2 text-[11px] font-semibold text-sidebar-foreground/50 uppercase tracking-wider mt-4">
            <span class="category-text">${e.label}</span>
        </div>
    `}function Ke(e){var r,l;const n=(r=e.children)==null?void 0:r.some(c=>k(c.href));let t="";e.children&&(t=e.children.map(c=>{const a=k(c.href),d=c.icon?h(c.icon,"w-4 h-4 flex-shrink-0"):"";return`
                <a href="${v(c.href)}" 
                   data-id="${c.id}"
                   class="submenu-link flex items-center gap-2.5 px-3 py-2 text-sm rounded-lg transition-colors
                          ${a?"bg-sidebar-accent text-primary font-medium":"text-sidebar-foreground/70 hover:bg-sidebar-accent hover:text-sidebar-foreground focus:bg-sidebar-accent focus:text-sidebar-foreground active:bg-sidebar-accent"}">
                    ${d}
                    <span>${c.label}</span>
                </a>
            `}).join(""));const o=((l=e.children)==null?void 0:l.map(c=>{const a=c.icon?h(c.icon,"w-4 h-4 flex-shrink-0"):"";return`
            <a href="${v(c.href)}" class="flex items-center gap-2.5 px-4 py-2 text-sm text-popover-foreground/70 hover:bg-muted hover:text-popover-foreground transition-colors">
                ${a}
                <span>${c.label}</span>
            </a>
        `}).join(""))||"",i=h(e.icon,"w-5 h-5 flex-shrink-0 text-sidebar-foreground/50 group-hover:text-sidebar-foreground transition-colors"),s=h("plus",`menu-arrow w-4 h-4 text-sidebar-foreground/50 transition-transform duration-300 ${n?"rotate-45":""}`);return`
        <div class="menu-item relative ${n?"is-open":""}" data-id="${e.id}">
            <button class="menu-toggle w-full h-11 flex items-center px-6 text-sidebar-foreground hover:bg-sidebar-accent focus:bg-sidebar-accent active:bg-sidebar-accent transition-colors duration-200 group">
                ${i}
                <span class="menu-text flex-1 text-left text-sm font-medium ml-3 truncate">${e.label}</span>
                ${s}
            </button>
            <div class="submenu overflow-hidden transition-all duration-300 ease-out ${n?"":"max-h-0"}">
                <div class="py-1 pl-10 pr-4 space-y-0.5">
                    ${t}
                </div>
            </div>
            <!-- Hover Popover - THEME-AWARE -->
            <div class="menu-popover absolute left-full top-0 ml-1 bg-popover text-popover-foreground rounded-lg shadow-xl border border-border py-2 min-w-[200px] z-[100] opacity-0 invisible transition-all duration-200">
                <div class="px-4 py-2 text-sm font-semibold border-b border-border">${e.label}</div>
                ${o}
            </div>
        </div>
    `}function Fe(e){const n=k(e.href),t=e.disabled,o=h(e.icon,`w-5 h-5 flex-shrink-0 transition-colors ${n?"text-primary":t?"text-sidebar-foreground/20":"text-sidebar-foreground/50 group-hover:text-sidebar-foreground"}`);return`
        <div class="menu-link relative" data-id="${e.id}">
            <a href="${t?"#":v(e.href||"#")}" 
               class="w-full h-11 flex items-center px-6 transition-colors duration-200 group
                      ${n?"bg-sidebar-accent text-primary":t?"text-sidebar-foreground/30 cursor-not-allowed":"text-sidebar-foreground hover:bg-sidebar-accent focus:bg-sidebar-accent active:bg-sidebar-accent"}"
               ${t?'onclick="return false;"':""}>
                ${o}
                <span class="menu-text flex-1 text-left text-sm font-medium ml-3 truncate">${e.label}</span>
                ${e.status?`<span class="status-badge text-[10px] bg-muted text-muted-foreground px-2 py-0.5 rounded font-medium">${e.status}</span>`:""}
            </a>
            <!-- Hover Tooltip - THEME-AWARE -->
            <div class="menu-tooltip absolute left-full top-1/2 -translate-y-1/2 ml-3 px-3 py-1.5 bg-popover text-popover-foreground text-xs rounded-lg border border-border whitespace-nowrap z-[100] opacity-0 invisible transition-all duration-200">
                ${e.label}
            </div>
        </div>
    `}function _e(e){e.querySelectorAll(".menu-item").forEach(t=>{if(t.classList.contains("is-open")){const o=t.querySelector(".submenu");o&&(o.style.maxHeight=o.scrollHeight+"px")}});const n=e.querySelector(".submenu-link.bg-sidebar-accent, .menu-link a.bg-sidebar-accent");n&&setTimeout(()=>{n.scrollIntoView({behavior:"instant",block:"center"})},50)}function Ge(e){e.querySelectorAll(".menu-toggle").forEach(n=>{n.addEventListener("click",Xe)}),e.querySelectorAll(".submenu-link, .menu-popover a, .menu-link a").forEach(n=>{n.addEventListener("click",()=>{window.innerWidth<1024&&A()})})}function Xe(e){const n=e.currentTarget.closest(".menu-item"),t=n.querySelector(".submenu"),o=n.querySelector(".menu-arrow"),i=n.classList.contains("is-open");document.getElementById("sidebar").querySelectorAll(".menu-item.is-open").forEach(r=>{if(r!==n){r.classList.remove("is-open");const l=r.querySelector(".submenu"),c=r.querySelector(".menu-arrow");l&&(l.style.maxHeight="0"),c&&c.classList.remove("rotate-45")}}),i?(n.classList.remove("is-open"),t.style.maxHeight="0",o.classList.remove("rotate-45")):(n.classList.add("is-open"),t.style.maxHeight=t.scrollHeight+"px",o.classList.add("rotate-45"))}function Ze(){const e=document.getElementById("sidebar"),n=document.getElementById("content");p=!p,e.classList.toggle("is-collapsed",p),p?(e.classList.remove("w-[260px]"),e.classList.add("w-[72px]"),n==null||n.classList.remove("lg:ml-[260px]"),n==null||n.classList.add("lg:ml-[72px]")):(e.classList.remove("w-[72px]"),e.classList.add("w-[260px]"),n==null||n.classList.remove("lg:ml-[72px]"),n==null||n.classList.add("lg:ml-[260px]"))}function Je(){m=!m,V()}function A(){m=!1,V()}function V(){const e=document.getElementById("sidebar"),n=document.getElementById("sidebar-overlay");m?(e.classList.remove("-translate-x-full"),n==null||n.classList.remove("hidden","opacity-0"),n==null||n.classList.add("opacity-100"),document.body.classList.add("overflow-hidden")):(e.classList.add("-translate-x-full"),n==null||n.classList.add("opacity-0"),setTimeout(()=>n==null?void 0:n.classList.add("hidden"),200),document.body.classList.remove("overflow-hidden"))}function Qe(){window.innerWidth>=1024&&(A(),document.body.classList.remove("overflow-hidden"))}typeof document<"u"&&(document.readyState==="loading"?document.addEventListener("DOMContentLoaded",f):f());const B=new Set([...document.querySelectorAll("script[type=module][src]")].map(e=>new URL(e.src,location.origin).href));function Ye(e){if(!e||e.target==="_blank"||e.hasAttribute("download")||e.getAttribute("href")==="#")return null;const n=new URL(e.href,location.origin);return n.origin!==location.origin||!n.pathname.startsWith("/admin")&&n.pathname!=="/"?null:n}async function q(e,n=!0){let t;try{t=await fetch(e)}catch{location.href=e;return}if(t.redirected&&t.url.includes("/admin/login.html")){location.href=t.url;return}if(!t.ok){location.href=e;return}const o=new DOMParser().parseFromString(await t.text(),"text/html"),i=o.querySelector("#content"),s=document.querySelector("#content");if(!i||!s){location.href=e;return}s.innerHTML=i.innerHTML,document.title=o.title,n&&history.pushState({},"",e),document.dispatchEvent(new CustomEvent("panel:navigated")),window.scrollTo(0,0);let r=0;const l=[];o.querySelectorAll("script[type=module][src]").forEach(c=>{const a=new URL(c.getAttribute("src"),location.origin).href;if(B.has(a))return;B.add(a),r++;const d=document.createElement("script");d.type="module",d.src=a,l.push(new Promise(I=>{d.onload=I,d.onerror=I})),document.body.appendChild(d)}),l.length&&await Promise.all(l),r||document.dispatchEvent(new CustomEvent("page:show",{detail:{path:location.pathname}}))}function en(){document.addEventListener("click",e=>{if(e.metaKey||e.ctrlKey||e.shiftKey||e.altKey||e.button!==0)return;const n=e.target.closest("a");if(!n)return;const t=Ye(n);t&&(e.preventDefault(),q(t.href))}),window.addEventListener("popstate",()=>q(location.href,!1))}function x(){document.querySelectorAll(".accordion").forEach(e=>{if(e.hasAttribute("data-accordion-init"))return;e.setAttribute("data-accordion-init","true");const n=e.hasAttribute("data-allow-multiple");e.querySelectorAll(".accordion-trigger").forEach(o=>{o.addEventListener("click",()=>{const s=o.closest(".accordion-item").querySelector(".accordion-content"),r=o.getAttribute("aria-expanded")==="true";!n&&!r&&e.querySelectorAll('.accordion-trigger[aria-expanded="true"]').forEach(l=>{l!==o&&(l.setAttribute("aria-expanded","false"),l.closest(".accordion-item").querySelector(".accordion-content").classList.remove("is-open"))}),o.setAttribute("aria-expanded",!r),s.classList.toggle("is-open",!r)})})})}typeof document<"u"&&(document.readyState==="loading"?document.addEventListener("DOMContentLoaded",x):x());function y(){document.querySelectorAll(".checkbox-card").forEach(e=>{if(e.hasAttribute("data-checkbox-init"))return;e.setAttribute("data-checkbox-init","true");const n=e.querySelector(".checkbox");n&&(e.classList.toggle("is-checked",n.checked),e.addEventListener("click",t=>{t.target!==n&&(n.checked=!n.checked,n.dispatchEvent(new Event("change",{bubbles:!0})))}),n.addEventListener("change",()=>{e.classList.toggle("is-checked",n.checked)}))})}typeof document<"u"&&(document.readyState==="loading"?document.addEventListener("DOMContentLoaded",y):y());function b(){document.querySelectorAll(".collapse-trigger").forEach(e=>{e.hasAttribute("data-collapse-init")||(e.setAttribute("data-collapse-init","true"),e.addEventListener("click",()=>{const n=e.getAttribute("data-target")||e.getAttribute("aria-controls"),t=n?document.getElementById(n):e.nextElementSibling;if(!t)return;const o=e.getAttribute("aria-expanded")==="true",i=e.closest(".collapse-card, .collapse-flush"),s=e.closest(".collapse-group[data-single]");s&&!o&&s.querySelectorAll('.collapse-trigger[aria-expanded="true"]').forEach(r=>{var l;if(r!==e){r.setAttribute("aria-expanded","false");const c=r.nextElementSibling;c&&c.classList.remove("is-open"),(l=r.closest(".collapse-card, .collapse-flush"))==null||l.classList.remove("is-open")}}),e.setAttribute("aria-expanded",!o),t.classList.toggle("is-open",!o),i&&i.classList.toggle("is-open",!o)}))})}typeof document<"u"&&(document.readyState==="loading"?document.addEventListener("DOMContentLoaded",b):b());function L(){document.querySelectorAll(".dropdown").forEach(e=>{if(e.hasAttribute("data-dropdown-init"))return;e.setAttribute("data-dropdown-init","true");const n=e.querySelector(".dropdown-trigger, .menu-btn, [data-dropdown-trigger]"),t=e.querySelector(".dropdown-menu, .menu");!n||!t||n.addEventListener("click",o=>{o.stopPropagation(),t.classList.contains("is-open"),document.querySelectorAll(".dropdown-menu.is-open, .dropdown .menu:not(.hidden)").forEach(i=>{i!==t&&(i.classList.remove("is-open"),i.classList.add("hidden"))}),t.classList.contains("dropdown-menu")?t.classList.toggle("is-open"):t.classList.toggle("hidden")})}),document.addEventListener("click",e=>{e.target.closest(".dropdown")||(document.querySelectorAll(".dropdown-menu.is-open").forEach(n=>{n.classList.remove("is-open")}),document.querySelectorAll(".dropdown .menu:not(.hidden)").forEach(n=>{n.classList.add("hidden")}))}),document.addEventListener("keydown",e=>{e.key==="Escape"&&(document.querySelectorAll(".dropdown-menu.is-open").forEach(n=>{n.classList.remove("is-open")}),document.querySelectorAll(".dropdown .menu:not(.hidden)").forEach(n=>{n.classList.add("hidden")}))})}typeof document<"u"&&(document.readyState==="loading"?document.addEventListener("DOMContentLoaded",L):L());window.toggleDropdown=function(e){const n=document.getElementById(e);n&&(document.querySelectorAll('[id$="-menu"], .dropdown-menu.is-open').forEach(t=>{t.id!==e&&t!==n&&(t.classList.add("hidden"),t.classList.remove("is-open"))}),n.classList.contains("dropdown-menu")?n.classList.toggle("is-open"):n.classList.toggle("hidden"))};function C(){document.querySelectorAll("[data-modal-target]").forEach(e=>{e.hasAttribute("data-modal-init")||(e.setAttribute("data-modal-init","true"),e.addEventListener("click",()=>{const n=e.getAttribute("data-modal-target");P(n)}))}),document.querySelectorAll("[data-modal-close]").forEach(e=>{e.hasAttribute("data-modal-close-init")||(e.setAttribute("data-modal-close-init","true"),e.addEventListener("click",()=>{const n=e.closest(".modal");n&&w(n.id)}))}),document.querySelectorAll(".modal").forEach(e=>{e.hasAttribute("data-modal-backdrop-init")||(e.setAttribute("data-modal-backdrop-init","true"),e.addEventListener("click",n=>{n.target===e&&w(e.id)}))}),document.addEventListener("keydown",e=>{if(e.key==="Escape"){const n=document.querySelector(".modal.is-open");n&&w(n.id)}})}function P(e){const n=document.getElementById(e),t=document.querySelector(`[data-modal-backdrop="${e}"]`)||document.querySelector(".modal-backdrop");n&&(document.body.style.overflow="hidden",t&&t.classList.add("is-open"),n.classList.add("is-open"))}function w(e){const n=document.getElementById(e),t=document.querySelector(`[data-modal-backdrop="${e}"]`)||document.querySelector(".modal-backdrop");n&&(n.classList.remove("is-open"),t&&t.classList.remove("is-open"),document.body.style.overflow="")}window.openModal=P;window.closeModal=w;typeof document<"u"&&(document.readyState==="loading"?document.addEventListener("DOMContentLoaded",C):C());function S(){document.querySelectorAll(".tabs").forEach(e=>{if(e.hasAttribute("data-tabs-init"))return;e.setAttribute("data-tabs-init","true");const n=e.querySelectorAll(".tabs-trigger"),t=e.querySelectorAll(".tabs-panel");n.forEach(o=>{o.addEventListener("click",()=>{const i=o.getAttribute("data-tab-target")||o.getAttribute("aria-controls");n.forEach(r=>r.classList.remove("is-active")),t.forEach(r=>r.classList.remove("is-active")),o.classList.add("is-active");const s=i?document.getElementById(i):null;s&&s.classList.add("is-active")})}),e.addEventListener("keydown",o=>{const i=document.activeElement;if(!i.classList.contains("tabs-trigger"))return;const s=Array.from(n),r=s.indexOf(i);let l;if(o.key==="ArrowRight"||o.key==="ArrowDown")l=(r+1)%s.length;else if(o.key==="ArrowLeft"||o.key==="ArrowUp")l=(r-1+s.length)%s.length;else if(o.key==="Home")l=0;else if(o.key==="End")l=s.length-1;else return;o.preventDefault(),s[l].focus(),s[l].click()})})}typeof document<"u"&&(document.readyState==="loading"?document.addEventListener("DOMContentLoaded",S):S());function M(){document.querySelectorAll("[data-drawer-target]").forEach(e=>{e.hasAttribute("data-drawer-init")||(e.setAttribute("data-drawer-init","true"),e.addEventListener("click",()=>{const n=e.getAttribute("data-drawer-target");z(n)}))}),document.querySelectorAll("[data-drawer-close]").forEach(e=>{e.hasAttribute("data-drawer-close-init")||(e.setAttribute("data-drawer-close-init","true"),e.addEventListener("click",()=>{const n=e.closest(".drawer");n&&g(n.id)}))}),document.querySelectorAll(".drawer-backdrop").forEach(e=>{e.hasAttribute("data-drawer-backdrop-init")||(e.setAttribute("data-drawer-backdrop-init","true"),e.addEventListener("click",()=>{const n=e.getAttribute("data-drawer-backdrop");n&&g(n)}))}),document.addEventListener("keydown",e=>{if(e.key==="Escape"){const n=document.querySelector(".drawer.is-open");n&&g(n.id)}})}function z(e){const n=document.getElementById(e),t=document.querySelector(`[data-drawer-backdrop="${e}"]`);n&&(document.body.style.overflow="hidden",t&&t.classList.add("is-open"),n.classList.add("is-open"))}function g(e){const n=document.getElementById(e),t=document.querySelector(`[data-drawer-backdrop="${e}"]`);n&&(n.classList.remove("is-open"),t&&t.classList.remove("is-open"),document.body.style.overflow="")}window.openDrawer=z;window.closeDrawer=g;typeof document<"u"&&(document.readyState==="loading"?document.addEventListener("DOMContentLoaded",M):M());function nn(e="top-right"){let n=document.querySelector(`.toast-container.toast-${e}`);return n||(n=document.createElement("div"),n.className=`toast-container toast-${e}`,document.body.appendChild(n)),n}function u(e={}){const{title:n="",description:t="",variant:o="default",duration:i=5e3,position:s="top-right",closable:r=!0}=e,l=nn(s),c=document.createElement("div");c.className=`toast toast-${o}`;const a={success:"ri-check-circle-line",warning:"ri-alert-line",destructive:"ri-close-circle-line",info:"ri-information-line",default:"ri-notification-3-line"};return c.innerHTML=`
        <i class="toast-icon ${a[o]||a.default}"></i>
        <div class="toast-content">
            ${n?`<div class="toast-title">${n}</div>`:""}
            ${t?`<div class="toast-description">${t}</div>`:""}
        </div>
        ${r?'<button class="toast-close"><i class="ri-close-line"></i></button>':""}
    `,r&&c.querySelector(".toast-close").addEventListener("click",()=>E(c)),l.appendChild(c),i>0&&setTimeout(()=>E(c),i),c}function E(e){e.classList.add("toast-exit"),setTimeout(()=>e.remove(),200)}const tn={show:u,success:e=>u({...e,variant:"success"}),warning:e=>u({...e,variant:"warning"}),error:e=>u({...e,variant:"destructive"}),info:e=>u({...e,variant:"info"})};window.toast=tn;window.showToast=u;window.dismissToast=E;var j=document.getElementsByClassName("alert-btn-close");for(let e=0;e<j.length;e++)j[e].addEventListener("click",function(){var t=this.parentNode;t.classList.add("animated","fadeOut"),setTimeout(()=>{t.remove()},1e3)});function on(){W(),f(),x(),y(),b(),L(),C(),S(),M()}document.addEventListener("DOMContentLoaded",()=>{on(),en(),document.addEventListener("click",async e=>{if(e.target.closest("#admin-logout")){try{await fetch("/admin/logout",{method:"POST"})}catch{}location.href="/admin/login.html"}}),window.addEventListener("load",()=>{document.body.classList.add("loaded")}),document.readyState==="complete"&&document.body.classList.add("loaded")});
