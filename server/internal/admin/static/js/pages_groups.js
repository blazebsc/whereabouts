import"./main-Ci-lluHu.js";import{$ as i,a as p,e as t,c as u,m as l,b as m}from"./admin-BD4wnv9x.js";function v(e){return`
        <div>
            <div class="group-row grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm cursor-pointer hover:bg-muted/30" data-id="${t(e.id)}">
                <div class="col-span-3 break-all">${l(e.id)}</div>
                <div class="col-span-3 break-all text-muted-foreground">${l(e.owner)}</div>
                <div class="col-span-2 text-muted-foreground">${m(e.created)}</div>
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
        </div>`}async function n(){try{const e=await p("/groups");i("#rows").innerHTML=e.length?e.map(v).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No groups.</div>'}catch(e){i("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-destructive">${t(e.message)}</div>`}}i("#rows").addEventListener("click",async e=>{if(e.target.closest("button"))return;const d=e.target.closest(".group-row");if(!d)return;const c=d.dataset.id,s=document.querySelector(`.detail[data-id="${CSS.escape(c)}"]`);if(!s.classList.contains("hidden")){s.classList.add("hidden");return}if(!s.dataset.loaded){try{const a=await p("/group/detail?id="+encodeURIComponent(c));s.innerHTML=Object.entries(a).filter(([r])=>r!=="id").map(([r,o])=>`<div class="mb-2"><span class="text-muted-foreground">${t(r)}</span>
                        <span class="font-medium ml-1">${o.length}</span>
                        <div class="font-mono text-xs text-muted-foreground break-all mt-0.5">${t(o.slice(0,5).join(", "))}${o.length>5?", …":""}</div></div>`).join("")}catch(a){s.textContent="Failed to load: "+a.message}s.dataset.loaded="1"}s.classList.remove("hidden")});i("#rows").addEventListener("click",e=>{const d=e.target.closest(".act-delete");d&&u("/groups/delete",{id:d.dataset.id},"DELETE this group and all its data",n)});i("#refresh").addEventListener("click",n);n();
