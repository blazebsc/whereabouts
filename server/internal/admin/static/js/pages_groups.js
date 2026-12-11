import"./main-DsLNlQ60.js";import{$ as i,a as m,e,c as v,m as p,b as x}from"./admin-BD4wnv9x.js";function f(t){return`
        <div>
            <div class="group-row grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm cursor-pointer hover:bg-muted/30" data-id="${e(t.id)}">
                <div class="col-span-3 break-all">${p(t.id)}</div>
                <div class="col-span-3 break-all text-muted-foreground">${p(t.owner)}</div>
                <div class="col-span-2 text-muted-foreground">${x(t.created)}</div>
                <div class="col-span-1 text-center font-medium">${e(t.groupKeyVersion)}</div>
                <div class="col-span-1 text-center font-medium">${e(t.members)}</div>
                <div class="col-span-2">
                    <span class="inline-block px-2 py-0.5 rounded-full text-xs font-medium bg-primary/10 text-primary">${e(t.plan||"—")}</span>
                </div>
            </div>
            <div class="detail hidden px-4 py-4 bg-muted/20 border-t border-border text-sm" data-id="${e(t.id)}"></div>
            <div class="px-4 pb-3">
                <button class="act-delete px-3 py-1.5 text-xs font-medium rounded-lg bg-destructive/10 text-destructive hover:bg-destructive/20 transition-colors" data-id="${e(t.id)}">
                    <i class="ri-delete-bin-line mr-1"></i>Delete group
                </button>
            </div>
        </div>`}async function o(){try{const t=await m("/groups");i("#rows").innerHTML=t.length?t.map(f).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No groups.</div>'}catch(t){i("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${e(t.message)}</div>`}}function u(){i("#rows").addEventListener("click",async t=>{if(t.target.closest("button"))return;const d=t.target.closest(".group-row");if(!d)return;const r=d.dataset.id,s=document.querySelector(`.detail[data-id="${CSS.escape(r)}"]`);if(!s.classList.contains("hidden")){s.classList.add("hidden");return}if(!s.dataset.loaded){try{const a=await m("/group/detail?id="+encodeURIComponent(r));s.innerHTML=Object.entries(a.counts||{}).map(([n,c])=>{var l;return`<div class="mb-2"><span class="text-muted-foreground">${e(n)}</span>
                            <span class="font-medium ml-1">${c}</span>
                            <div class="font-mono text-xs text-muted-foreground break-all mt-0.5">${e((((l=a.samples)==null?void 0:l[n])||[]).join(", "))}${c>5?", …":""}</div></div>`}).join("")}catch(a){s.textContent="Failed to load: "+a.message}s.dataset.loaded="1"}s.classList.remove("hidden")}),i("#rows").addEventListener("click",t=>{const d=t.target.closest(".act-delete");d&&v("/groups/delete",{id:d.dataset.id},"DELETE this group and all its data",o)}),i("#refresh").addEventListener("click",o),o()}document.addEventListener("page:show",t=>{t.detail&&t.detail.path==="/admin/pages/groups.html"&&u()});u();
