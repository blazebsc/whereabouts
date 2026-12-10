import"./main-DsLNlQ60.js";import{$ as i,a as m,e as t,c as l,b as x}from"./admin-BD4wnv9x.js";const o=e=>`<span class="inline-flex items-center justify-center min-w-8 px-2 py-0.5 rounded-full text-xs font-medium bg-muted/60 text-foreground">${e}</span>`;function g(e){return`
        <div>
            <div class="user-row grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm cursor-pointer hover:bg-muted/30" data-id="${t(e.id)}">
                <div class="col-span-4 font-medium text-foreground break-all">${t(e.email||"(no email)")}</div>
                <div class="col-span-2 text-muted-foreground">${x(e.registered)}</div>
                <div class="col-span-2 text-center">${o(e.sessions)}</div>
                <div class="col-span-2 text-center">${o(e.devices)}</div>
                <div class="col-span-2 text-center">${o(e.codes)}</div>
            </div>
            <div class="detail hidden px-4 py-4 bg-muted/20 border-t border-border text-sm" data-id="${t(e.id)}"></div>
            <div class="px-4 pb-3 flex gap-2">
                <button class="act-revoke px-3 py-1.5 text-xs font-medium rounded-lg bg-warning/10 text-warning hover:bg-warning/20 transition-colors" data-id="${t(e.id)}" data-email="${t(e.email)}">
                    <i class="ri-logout-box-r-line mr-1"></i>Revoke sessions
                </button>
                <button class="act-delete px-3 py-1.5 text-xs font-medium rounded-lg bg-destructive/10 text-destructive hover:bg-destructive/20 transition-colors" data-id="${t(e.id)}" data-email="${t(e.email)}">
                    <i class="ri-delete-bin-line mr-1"></i>Delete account
                </button>
            </div>
        </div>`}async function n(){try{const e=await m("/users");i("#rows").innerHTML=e.length?e.map(g).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No accounts.</div>'}catch(e){i("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${t(e.message)}</div>`}}function u(){i("#rows").addEventListener("click",async e=>{if(e.target.closest("button"))return;const a=e.target.closest(".user-row");if(!a)return;const c=a.dataset.id,s=document.querySelector(`.detail[data-id="${CSS.escape(c)}"]`);if(!s.classList.contains("hidden")){s.classList.add("hidden");return}if(!s.dataset.loaded){try{const r=await m("/user/detail?id="+encodeURIComponent(c));s.innerHTML=Object.entries(r).map(([p,v])=>`<span class="inline-block mr-4 mb-1"><span class="text-muted-foreground">${t(p)}:</span> <span class="font-medium">${t(v)}</span></span>`).join("")}catch(r){s.textContent="Failed to load: "+r.message}s.dataset.loaded="1"}s.classList.remove("hidden")}),i("#rows").addEventListener("click",e=>{const d=e.target.closest(".act-revoke");if(d){l("/users/revoke",{userId:d.dataset.id},"Revoke all sessions for "+d.dataset.email,n);return}const a=e.target.closest(".act-delete");a&&l("/users/delete",{userId:a.dataset.id},"DELETE account "+a.dataset.email+" and all its data",n)}),i("#refresh").addEventListener("click",n),n()}document.addEventListener("page:show",e=>{e.detail&&e.detail.path==="/admin/pages/users.html"&&u()});u();
