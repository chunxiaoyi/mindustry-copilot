const M=Team.sharded; let T=0, core=null, guns=[], mach=[], prev={}, stolen=0, cnt={};
function log(s){ print("LAB "+s); }
function free(b,x,y){ let o=Math.floor((b.size-1)/2); for(let dx=0;dx<b.size;dx++) for(let dy=0;dy<b.size;dy++){ let t=Vars.world.tile(x+dx-o,y+dy-o); if(t==null||t.block()!=Blocks.air||t.build!=null||t.floor().isDeep()) return false; } return true; }
function put(b,near,far){ for(let k=0;k<6000;k++){ let a=Math.random()*6.283,d=near+Math.random()*(far-near); let x=Math.round(core.tile.x+Math.cos(a)*d), y=Math.round(core.tile.y+Math.sin(a)*d); if(free(b,x,y)){ Vars.world.tile(x,y).setNet(b,M,0); return Vars.world.build(x,y);} } return null; }
let units=[], isHawk=false;
Events.on(PlayEvent, e=>Time.runTask(120,()=>{ try{
  core=M.core(); let r=Vars.state.rules; r.waves=false; r.canGameOver=false; r.infiniteResources=false; r.disableUnitCap=true; Call.setRules(r);
  Vars.content.items().each(i=>{ core.items.set(i, Math.floor(core.storageCapacity*0.8)); });
  for(let i=0;i<8;i++) { let g=put(Blocks.ripple,12,30); if(g) guns.push(g); }
  for(let i=0;i<2;i++) { let g=put(Blocks.pyratiteMixer,10,25); if(g) mach.push(g); }
  for(let i=0;i<2;i++) { let g=put(Blocks.kiln,10,25); if(g) mach.push(g); }
  mach.push(put(Blocks.overdriveDome,10,20));
  let src=put(Blocks.powerSource,8,12); mach.forEach(m=>{ src.configure(java.lang.Integer(m.pos())); });
  for(let i=0;i<6;i++){ let u=UnitTypes.flare.spawn(M, core.x+30+i*6, core.y+40); units.push(u); }
  log("ready core "+core.tile.x+","+core.tile.y+" guns "+guns.map(g=>g.tile.x+","+g.tile.y).join(" ")); T=1;
}catch(x){ log("ERR "+x+" "+x.stack); } }));
Events.run(Trigger.update, ()=>{ if(T==0) return; T++;
  M.data().units.each(u=>{ if(u.type!=UnitTypes.flare) return; let c=u.controller(), k=(c instanceof LogicAI)? (c.controller!=null && String(c.controller.code).indexOf("# claude-haul")==0?"ours":"other") : u.isPlayer()?"player":(c instanceof CommandAI && c.hasCommand())?"order":"free";
    if(prev[u.id]!==undefined && prev[u.id]!="free" && prev[u.id]!="ours" && k=="ours") { stolen++; log("STOLEN from "+prev[u.id]); }
    prev[u.id]=k; cnt[k]=(cnt[k]||0)+1; });
  if(T%600==0){ Vars.content.items().each(i=>{ core.items.set(i, Math.max(core.items.get(i),Math.floor(core.storageCapacity*0.8))); });
    let e=0; guns.forEach(g=>{ if(!g.hasAmmo()) e++; }); let s=0; mach.forEach(m=>{ if(m!=null&&m.efficiency<=0) s++; });
    let tot=0; for(let k in cnt) tot+=cnt[k]; log("t="+T/60+" guns empty "+e+"/"+guns.length+" ammo "+guns.map(g=>g.totalAmmo).join(",")+" machines still "+s+"/"+mach.length+" flares "+Object.keys(cnt).map(k=>k+" "+Math.round(cnt[k]*100/tot)+"%").join(" ")+" stolen "+stolen); cnt={}; }
  if(new java.io.File("/tmp/work/net/cmd.js").exists()){ let f=new java.io.File("/tmp/work/net/cmd.js"); let s=new Fi(f).readString(); f.delete(); try{ log("cmd: "+eval(String(s))); }catch(x){ log("cmd ERR "+x); } }
});
