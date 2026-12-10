import"./main-CtRNi2XU.js";import{$ as a,a as p,e as t,c as m,m as c,b as u}from"./admin-BD4wnv9x.js";function v(e){return`
        <div>
            <div class="group-row grid grid-cols-12 gap-4 px-4 py-3 items-center text-sm cursor-pointer hover:bg-muted/30" data-id="${t(e.id)}">
                <div class="col-span-3 break-all">${c(e.id)}</div>
                <div class="col-span-3 break-all text-muted-foreground">${c(e.owner)}</div>
                <div class="col-span-2 text-muted-foreground">${u(e.created)}</div>
                <div class="col-span-1 text-center font-medium">${t(e.groupKeyVersion)}</div>
                <div class="col-span-1 text-center font-medium">${t(e.members)}</div>
                <div class="col-span-2">
                    <span class="inline-block px-2 py-0.5 rounded-full text-xs font-medium bg-primary/10 text-primary">${t(e.plan||"—")}</span>
                </div>
            </div>
            <div class="detail hidden px-4 py-4 bg-muted/20 border-t border-border text-sm" data-id="${t(e.id)}"></div>
            <div class="px-4 pb-3">
                <button class="act-delete px-3 py-1.5 text-xs font-medium rounded-lg bg-rose-100 dark:bg-rose-900/30 text-rose-700 dark:text-rose-300 hover:bg-rose-200 dark:hover:bg-rose-900/50 transition-colors" data-id="${t(e.id)}">
                    <i class="ri-delete-bin-line mr-1"></i>Delete group
                </button>
            </div>
        </div>`}async function n(){try{const e=await p("/groups");a("#rows").innerHTML=e.length?e.map(v).join(""):'<div class="px-4 py-3 text-sm text-muted-foreground">No groups.</div>'}catch(e){a("#rows").innerHTML=`<div class="px-4 py-3 text-sm text-rose-600">${t(e.message)}</div>`}}a("#rows").addEventListener("click",async e=>{if(e.target.closest("button"))return;const d=e.target.closest(".group-row");if(!d)return;const l=d.dataset.id,s=document.querySelector(`.detail[data-id="${CSS.escape(l)}"]`);if(!s.classList.contains("hidden")){s.classList.add("hidden");return}if(!s.dataset.loaded){try{const i=await p("/group/detail?id="+encodeURIComponent(l));s.innerHTML=Object.entries(i).filter(([o])=>o!=="id").map(([o,r])=>`<div class="mb-2"><span class="text-muted-foreground">${t(o)}</span>
                        <span class="font-medium ml-1">${r.length}</span>
                        <div class="font-mono text-xs text-muted-foreground break-all mt-0.5">${t(r.slice(0,5).join(", "))}${r.length>5?", …":""}</div></div>`).join("")}catch(i){s.textContent="Failed to load: "+i.message}s.dataset.loaded="1"}s.classList.remove("hidden")});a("#rows").addEventListener("click",e=>{const d=e.target.closest(".act-delete");d&&m("/groups/delete",{id:d.dataset.id},"DELETE this group and all its data",n)});a("#refresh").addEventListener("click",n);n();
