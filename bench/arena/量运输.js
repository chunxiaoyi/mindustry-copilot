const T=8; const M=Team.sharded;
function log(s){ print("LAB "+s); }
function put(b,x,y,rot,cfg){ let t=Vars.world.tile(x,y); t.setBlock(b, M, rot||0); if(cfg) t.build.configureAny(cfg); return t.build; }
function r2(v){return Math.round(v*100)/100;}
let en2=null, on=false,ticks=0,inner=false,cases=[];
function sink(b){ // counts and empties a container each tick
  return {b:b,n:0,t:0}; }
function crafters(){
  Vars.content.blocks().each(b=>{ if(b instanceof GenericCrafter && !(b.requirements.length==0)){ let ct=b.craftTime, s="CRAFT "+b.name+" t="+r2(ct/60)+"s";
    b.consumers.forEach(c=>{ if(c instanceof ConsumeItems) c.items.forEach(i=>s+=" -"+i.item.name+" "+r2(i.amount*60/ct)+"/s"); else if(c instanceof ConsumeLiquid) s+=" -"+c.liquid.name+" "+r2(c.amount*60)+"/s"; else if(c instanceof ConsumeLiquids) c.liquids.forEach(l=>s+=" -"+l.liquid.name+" "+r2(l.amount*60)+"/s"); else if(c instanceof ConsumePower) s+=" -power "+r2(c.usage*60)+"/s"; });
    if(b.outputItems) b.outputItems.forEach(i=>s+=" => "+i.item.name+" "+r2(i.amount*60/ct)+"/s"); if(b.outputLiquids) b.outputLiquids.forEach(l=>s+=" => "+l.liquid.name+" "+r2(l.amount*60)+"/s"); log(s); } 
   if(b instanceof Turret && b.coolant){ let a=b.coolant.amount; log("COOL "+b.name+" water +"+r2(a*Liquids.water.heatCapacity*b.coolantMultiplier*100)+"% cryo +"+r2(a*Liquids.cryofluid.heatCapacity*b.coolantMultiplier*100)+"% uses "+r2(a*60)+"/s"); }
   if(b instanceof Reconstructor){ let s="RECON "+b.name+" "+b.constructTime/60+"s"; b.consumers.forEach(c=>{ if(c instanceof ConsumeItems) c.items.forEach(i=>s+=" "+i.item.name+" "+i.amount); else if(c instanceof ConsumeLiquid) s+=" "+c.liquid.name+" "+r2(c.amount*60)+"/s"; else if(c instanceof ConsumePower) s+=" power "+r2(c.usage*60);}); log(s); }
   if(b instanceof OverdriveProjector){ log("OVER "+b.name+" boost="+b.speedBoost+" phase+="+b.speedBoostPhase+" range="+r2(b.range/T)+" use="+b.useTime/60+"s"); }
  });
}
function setup(){
  let W=Vars.world; W.tiles.eachTile(t=>{ if(t.build==null||!(t.build instanceof CoreBlock.CoreBuild)){ if(t.x>2&&t.y>2&&t.x<W.width()-2&&t.y<W.height()-2&&!(t.block() instanceof CoreBlock)){ t.setFloor(Blocks.stone); t.setOverlay(Blocks.air); t.setBlock(Blocks.air);} } });
  Vars.state.rules.waves=false; Vars.state.rules.infiniteResources=false; Vars.state.rules.teams.get(M).infiniteResources=false; Vars.state.rules.teams.get(M).cheat=false; en2=Team.crux; Vars.state.rules.canGameOver=false; Time.setDeltaProvider(()=>1);
  let S=Items.copper;
  // --- mass drivers. y rows
  let drv=(x,y)=>{ let d=put(Blocks.massDriver,x,y); return d; };
  let powered=[];
  let feed=(d)=>{ let x=d.tileX(),y=d.tileY(); for(let i=-1;i<=1;i++) put(Blocks.itemSource,x+i,y+2,0,S); };
  let node=(d)=>{ let p=put(Blocks.powerSource,d.tileX()+2,d.tileY()+1); };
  let out=(d,name)=>{ let c=put(Blocks.vault,d.tileX()-3,d.tileY()); let s={name:name,b:c,n:0}; cases.push(s); };
  let y=20;
  { let a=drv(150,y), b=drv(100,y); a.link=b.pos(); feed(a); node(a); node(b); out(b,"driver one hop 50"); }
  y=40; { let a=drv(150,y), b=drv(100,y), c=drv(50,y); a.link=b.pos(); b.link=c.pos(); feed(a); node(a);node(b);node(c); out(c,"driver relay by one (50+50)"); }
  y=60; { let a=drv(150,y), b=drv(100,y), b2=drv(97,y), c=drv(47,y); a.link=b.pos(); b2.link=c.pos(); feed(a); node(a);put(Blocks.powerSource,100,y+2);put(Blocks.powerSource,97,y+2);node(c); out(c,"driver relay by touching pair"); }
  // belts
  let belt=(yy,block,n,nin,name)=>{ let x0=20; if(nin>=1) put(Blocks.itemSource,x0-1,yy,0,S); if(nin>=2) put(Blocks.itemSource,x0,yy+1,0,S); if(nin>=3) put(Blocks.itemSource,x0,yy-1,0,S); for(let i=0;i<n;i++) put(block,x0+i,yy,0); let c=put(Blocks.vault,x0+n+1,yy); cases.push({name:name,b:c,n:0}); };
  belt(80,Blocks.titaniumConveyor,20,1,"titanium belt"); belt(86,Blocks.plastaniumConveyor,20,1,"plastanium belt, 1 input"); belt(92,Blocks.plastaniumConveyor,20,3,"plastanium belt, 3 inputs"); belt(98,Blocks.conveyor,20,1,"basic belt");
  { // two titanium belts into plastanium
    let yy=104; put(Blocks.itemSource,14,yy,0,S); for(let i=15;i<20;i++) put(Blocks.titaniumConveyor,i,yy,0); for(let i=20;i<40;i++) put(Blocks.plastaniumConveyor,i,yy,0); cases.push({name:"plastanium belt fed by one titanium belt",b:put(Blocks.vault,41,yy),n:0}); }
  { let yy=110; put(Blocks.itemSource,19,yy,0,S); for(let i=20;i<40;i++) put(Blocks.plastaniumConveyor,i,yy,0); put(Blocks.itemSource,25,yy+5,0,S); for(let j=4;j>=1;j--) put(Blocks.plastaniumConveyor,25,yy+j,3); cases.push({name:"plastanium belt, 2 loading heads merged",b:put(Blocks.vault,41,yy),n:0}); }
  { let yy=122; put(Blocks.itemSource,19,yy,0,S); for(let i=20;i<40;i++) put(Blocks.plastaniumConveyor,i,yy,0); [25,29].forEach(xx=>{ put(Blocks.itemSource,xx,yy+5,0,S); for(let j=4;j>=1;j--) put(Blocks.plastaniumConveyor,xx,yy+j,3); }); cases.push({name:"plastanium belt, 3 loading heads merged",b:put(Blocks.vault,41,yy),n:0}); }
  { let yy=134; for(let k=0;k<3;k++){ let sy=yy-1+k; put(Blocks.itemSource,14,sy,0,S);} for(let i=15;i<20;i++) put(Blocks.titaniumConveyor,i,yy,0); for(let i=15;i<=20;i++){ put(Blocks.titaniumConveyor,i,yy+1,i==20?3:0); put(Blocks.titaniumConveyor,i,yy-1,i==20?1:0);} for(let i=20;i<40;i++) put(Blocks.plastaniumConveyor,i,yy,0); cases.push({name:"plastanium belt, 1 head fed by 3 titanium belts",b:put(Blocks.vault,41,yy),n:0}); }
  // unloader speed
  { let v=put(Blocks.vault,60,80); v.items.set(S,1000); put(Blocks.unloader,62,80,0,S); for(let i=63;i<70;i++) put(Blocks.titaniumConveyor,i,80,0); cases.push({name:"unloader -> titanium belt",b:put(Blocks.vault,71,80),n:0,src:v}); }
  { let v=put(Blocks.vault,60,88); v.items.set(S,1000); put(Blocks.unloader,62,88,0,S); cases.push({name:"unloader -> plastanium belt",b:put(Blocks.vault,74,88),n:0,src:v}); for(let i=63;i<73;i++) put(Blocks.plastaniumConveyor,i,88,0); }
  // vault against core
  let core=M.core(); let cap0=core.getMaximumAccepted(S); let cs=core.block.size, h=Math.floor((cs-1)/2)+0; let vx=core.tileX()+Math.floor(cs/2)+2, vy=core.tileY(); 
  let v=put(Blocks.vault,vx,vy); log("CORE "+core.block.name+" size "+cs+" cap before="+cap0+" after vault="+core.getMaximumAccepted(S)+" linked="+(v.linkedCore!=null)+" share items="+(v.items==core.items));
  let c2=put(Blocks.vault,vx+3,vy); log("second vault touching only the first: linked="+(c2.linkedCore!=null)+" cap="+core.getMaximumAccepted(S));
  core.items.set(Items.titanium,500); core.items.set(S,0); put(Blocks.unloader,vx,vy+2,0,Items.titanium); let vv=put(Blocks.container,vx,vy+3); 
  put(Blocks.itemSource,vx,vy-2,0,Items.lead); let lead0=core.items.get(Items.lead);
  Time.runTask(300,()=>log("unloader on the vault side pulled titanium from the core: container has "+vv.items.get(Items.titanium)+"; lead fed into the vault reached the core: "+(core.items.get(Items.lead)-lead0)));
  // decoys
  let E2=Team.crux; let gx=150, gy=150;
  let near=put(Blocks.combustionGenerator,gx,gy), far=put(Blocks.combustionGenerator,gx+40,gy); far.items.add(Items.coal,30);
  let probe=(ty,x,y)=>{ let u=ty.create(E2); u.set(x*T,y*T); let a=new FlyingAI(); a.unit(u); let t=a.findMainTarget(u.x,u.y,u.type.maxRange,true,true); return t==null?"none":(t.block?t.block.name+"@"+t.tileX()+","+t.tileY():""+t); };
  Time.runTask(60,()=>{ log("flare near an EMPTY generator ("+gx+") with a fuelled one 40 tiles on -> "+probe(UnitTypes.flare,gx-10,gy)); near.items.add(Items.coal,30); });
  Time.runTask(120,()=>{ log("flare after 1 coal is put in the near one -> "+probe(UnitTypes.flare,gx-10,gy)+" status "+near.status());
    let bat=put(Blocks.battery,gx,gy+20), con=put(Blocks.container,gx,gy+30), con2=put(Blocks.container,gx+20,gy+30); con2.items.add(S,5); log("zenith near empty battery, empty container; container with 5 copper further -> "+probe(UnitTypes.zenith,gx-10,gy+25)+"  quad -> "+probe(UnitTypes.quad,gx-10,gy+25)+"  horizon -> "+probe(UnitTypes.horizon,gx-10,gy+25)+"  eclipse -> "+probe(UnitTypes.eclipse,gx-10,gy+25)); });
  on=true;
}

Events.on(PlayEvent, e=>Time.runTask(60,()=>{ try{setup();}catch(x){log("ERR "+x+" "+x.stack);} }));
Events.run(Trigger.update,()=>{ if(!on||inner) return; inner=true; for(let k=0;k<20;k++){ Vars.logic.update(); ticks++; cases.forEach(c=>{ let it=c.b.items; c.n+=it.total(); it.clear(); if(c.src) c.src.items.set(Items.copper,1000); if(ticks==3600) c.n0=c.n; }); if(ticks==3600*4){ cases.forEach(c=>log("RATE "+c.name+" = "+r2((c.n-c.n0)/180)+" items/s")); log("DONE"); java.lang.System.exit(0);} } inner=false; });
