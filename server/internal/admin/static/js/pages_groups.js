import"./main-DsLNlQ60.js";import{$ as i,a as p,e as t,c as m,m as l,b as v}from"./admin-BD4wnv9x.js";function x(e){return`
        <div>
            <div class="group-row grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm cursor-pointer hover:bg-muted/30" data-id="${t(e.id)}">
                <div class="col-span-3 break-all">${l(e.id)}</div>
                <div class="col-span-3 break-all text-muted-foreground">${l(e.owner)}</div>
                <div class="col-span-2 text-muted-foreground">${v(e.created)}</div>
                <div class="col-span-1 text-center font-medium">${t(e.groupKeyVersion)}</div>
                <div class="col-span-1 text-center font-medium">${t(e.members)}</div>
                <div class="col-span-2">
                    <span class="inline-block px-2 py-0.5 rounded-full text-xs font-medium bg-primary/10 text-primary">${t(e.plan||"—")}</span>
                </div>
            </div>
            <div class="detail hidden px-4 py-4 bg-muted/20 border-t border-border text-sm" data-id="${t(e.id)}"></div>
            <div class="px-4 pb-3">
                <button class="act-delete px-3 py-1.5 text-xs font-medium rounded-lg bg-destructive/10 text-destructive hover:bg-destructive/20 transition-colors" data-id="${t(e.id)}">
                    <i class="ri-delete-bin-line mr-1"></i>Delete group
                </button>
            </div>
        </div>`}async function r(){try{const e=await p("/groups");i("#rows").innerHTML=e.length?e.map(x).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No groups.</div>'}catch(e){i("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${t(e.message)}</div>`}}function u(){i("#rows").addEventListener("click",async e=>{if(e.target.closest("button"))return;const s=e.target.closest(".group-row");if(!s)return;const c=s.dataset.id,d=document.querySelector(`.detail[data-id="${CSS.escape(c)}"]`);if(!d.classList.contains("hidden")){d.classList.add("hidden");return}if(!d.dataset.loaded){try{const a=await p("/group/detail?id="+encodeURIComponent(c));d.innerHTML=Object.entries(a).filter(([o])=>o!=="id").map(([o,n])=>`<div class="mb-2"><span class="text-muted-foreground">${t(o)}</span>
                            <span class="font-medium ml-1">${n.length}</span>
                            <div class="font-mono text-xs text-muted-foreground break-all mt-0.5">${t(n.slice(0,5).join(", "))}${n.length>5?", …":""}</div></div>`).join("")}catch(a){d.textContent="Failed to load: "+a.message}d.dataset.loaded="1"}d.classList.remove("hidden")}),i("#rows").addEventListener("click",e=>{const s=e.target.closest(".act-delete");s&&m("/groups/delete",{id:s.dataset.id},"DELETE this group and all its data",r)}),i("#refresh").addEventListener("click",r),r()}document.addEventListener("page:show",e=>{e.detail&&e.detail.path==="/admin/pages/groups.html"&&u()});u();
