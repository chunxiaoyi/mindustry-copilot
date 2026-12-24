const M=Team.sharded; let T=0, core=null;
function log(s){ print("LAB "+s); }
let zen=[], other=[];
Events.on(PlayEvent, e=>Time.runTask(120,()=>{ try{
  core=M.core(); let r=Vars.state.rules; r.waves=false; r.canGameOver=false; r.infiniteResources=false; r.disableUnitCap=true; r.fog=false; Call.setRules(r);
  Vars.content.items().each(i=>{ core.items.set(i, Math.floor(core.storageCapacity*0.8)); });
  Groups.unit.each(u=>{ if(u.team!=M) u.kill(); });
  for(let i=0;i<14;i++) zen.push(UnitTypes.zenith.spawn(M, core.x+(i%5)*24-60, core.y+60+24*Math.floor(i/5)));
  log("ready core "+core.tile.x+","+core.tile.y+" enemy cores "+Team.crux.cores().size+" buildings "+Team.crux.data().buildings.size+" expl "+r.damageExplosions); T=1;
}catch(x){ log("ERR "+x+" "+x.stack); } }));
let last=-1;
Events.run(Trigger.update, ()=>{ if(T==0) return; T++;
  if(T%120==0){ let s=zen.filter(u=>u.isValid()).map(u=>Math.round(u.dst(core)/8)+(u.controller() instanceof LogicAI?"L":u.isPlayer()?"P":"c")+u.stack.amount).join(" "); let n=Team.crux.data().buildings.size; if(n!=last||T%1200==0) log("t="+T/60+" crux "+n+" cores "+Team.crux.cores().size+" zeniths "+s); last=n; }
  if(new java.io.File("/tmp/work/net/cmd.js").exists()){ let f=new java.io.File("/tmp/work/net/cmd.js"); let s=new Fi(f).readString(); f.delete(); try{ log("cmd: "+eval(String(s))); }catch(x){ log("cmd ERR "+x); } }
});
