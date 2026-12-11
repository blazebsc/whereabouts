import"./main-BLRuwVBO.js";import{$ as n,a as p,e as t,c as u,b}from"./admin-BD4wnv9x.js";const c=e=>`<span class="inline-flex items-center justify-center min-w-8 px-2 py-0.5 rounded-full text-xs font-medium bg-muted/60 text-foreground">${e}</span>`;function w(e){return`
        <div>
            <div class="user-row grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm cursor-pointer hover:bg-muted/30" data-id="${t(e.id)}">
                <div class="col-span-4 font-medium text-foreground break-all">${t(e.email||"(no email)")}</div>
                <div class="col-span-2 text-muted-foreground">${b(e.registered)}</div>
                <div class="col-span-2 text-center">${c(e.sessions)}</div>
                <div class="col-span-2 text-center">${c(e.devices)}</div>
                <div class="col-span-2 text-center">${c(e.codes)}</div>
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
        </div>`}let l=[];function v(){var i;const e=(((i=n("#search"))==null?void 0:i.value)||"").trim().toLowerCase(),a=e?l.filter(s=>(s.email||"").toLowerCase().includes(e)||(s.id||"").toLowerCase().includes(e)):l;n("#rows").innerHTML=a.length?a.map(w).join(""):`<div class="px-4 py-3 text-sm text-muted-foreground">${e?"No accounts match “"+t(e)+"”.":"No accounts."}</div>`}async function r(){try{l=await p("/users?limit=500"),v()}catch(e){n("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${t(e.message)}</div>`}}function x(){var e;n("#rows").addEventListener("click",async a=>{if(a.target.closest("button"))return;const s=a.target.closest(".user-row");if(!s)return;const m=s.dataset.id,d=document.querySelector(`.detail[data-id="${CSS.escape(m)}"]`);if(!d.classList.contains("hidden")){d.classList.add("hidden");return}if(!d.dataset.loaded){try{const o=await p("/user/detail?id="+encodeURIComponent(m));d.innerHTML=Object.entries(o).map(([g,f])=>`<span class="inline-block mr-4 mb-1"><span class="text-muted-foreground">${t(g)}:</span> <span class="font-medium">${t(f)}</span></span>`).join("")}catch(o){d.textContent="Failed to load: "+o.message}d.dataset.loaded="1"}d.classList.remove("hidden")}),n("#rows").addEventListener("click",a=>{const i=a.target.closest(".act-revoke");if(i){u("/users/revoke",{userId:i.dataset.id},"Revoke all sessions for "+i.dataset.email,r);return}const s=a.target.closest(".act-delete");s&&u("/users/delete",{userId:s.dataset.id},"DELETE account "+s.dataset.email+" and all its data",r)}),n("#refresh").addEventListener("click",r),(e=n("#search"))==null||e.addEventListener("input",v),r()}document.addEventListener("page:show",e=>{e.detail&&e.detail.path==="/admin/pages/users.html"&&x()});x();
