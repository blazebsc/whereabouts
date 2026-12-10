import"./main-CNTUPz0b.js";import{$ as d,a as m,e as t,c as l,b as v}from"./admin-BD4wnv9x.js";const n=e=>`<span class="inline-flex items-center justify-center min-w-8 px-2 py-0.5 rounded-full text-xs font-medium bg-muted/60 text-foreground">${e}</span>`;function x(e){return`
        <div>
            <div class="user-row grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm cursor-pointer hover:bg-muted/30" data-id="${t(e.id)}">
                <div class="col-span-4 font-medium text-foreground break-all">${t(e.email||"(no email)")}</div>
                <div class="col-span-2 text-muted-foreground">${v(e.registered)}</div>
                <div class="col-span-2 text-center">${n(e.sessions)}</div>
                <div class="col-span-2 text-center">${n(e.devices)}</div>
                <div class="col-span-2 text-center">${n(e.codes)}</div>
            </div>
            <div class="detail hidden px-4 py-4 bg-muted/20 border-t border-border text-sm" data-id="${t(e.id)}"></div>
            <div class="px-4 pb-3 flex gap-2">
                <button class="act-revoke px-3 py-1.5 text-xs font-medium rounded-lg bg-amber-100 dark:bg-amber-900/30 text-amber-700 dark:text-amber-300 hover:bg-amber-200 dark:hover:bg-amber-900/50 transition-colors" data-id="${t(e.id)}" data-email="${t(e.email)}">
                    <i class="ri-logout-box-r-line mr-1"></i>Revoke sessions
                </button>
                <button class="act-delete px-3 py-1.5 text-xs font-medium rounded-lg bg-rose-100 dark:bg-rose-900/30 text-rose-700 dark:text-rose-300 hover:bg-rose-200 dark:hover:bg-rose-900/50 transition-colors" data-id="${t(e.id)}" data-email="${t(e.email)}">
                    <i class="ri-delete-bin-line mr-1"></i>Delete account
                </button>
            </div>
        </div>`}async function i(){try{const e=await m("/users");d("#rows").innerHTML=e.length?e.map(x).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No accounts.</div>'}catch(e){d("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-rose-600">${t(e.message)}</div>`}}d("#rows").addEventListener("click",async e=>{if(e.target.closest("button"))return;const a=e.target.closest(".user-row");if(!a)return;const c=a.dataset.id,s=document.querySelector(`.detail[data-id="${CSS.escape(c)}"]`);if(!s.classList.contains("hidden")){s.classList.add("hidden");return}if(!s.dataset.loaded){try{const o=await m("/user/detail?id="+encodeURIComponent(c));s.innerHTML=Object.entries(o).map(([u,p])=>`<span class="inline-block mr-4 mb-1"><span class="text-muted-foreground">${t(u)}:</span> <span class="font-medium">${t(p)}</span></span>`).join("")}catch(o){s.textContent="Failed to load: "+o.message}s.dataset.loaded="1"}s.classList.remove("hidden")});d("#rows").addEventListener("click",e=>{const r=e.target.closest(".act-revoke");if(r){l("/users/revoke",{userId:r.dataset.id},"Revoke all sessions for "+r.dataset.email,i);return}const a=e.target.closest(".act-delete");a&&l("/users/delete",{userId:a.dataset.id},"DELETE account "+a.dataset.email+" and all its data",i)});d("#refresh").addEventListener("click",i);i();
