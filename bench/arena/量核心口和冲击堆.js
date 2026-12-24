const T=8, M=Team.sharded; function log(s){ print("LAB "+s); } let on=false,tk=0,inner=false,st={};
function put(b,x,y,rot,cfg){ let t=Vars.world.tile(x,y); t.setBlock(b, M, rot||0); if(cfg) t.build.configureAny(cfg); return t.build; }
function link(a,b){ a.power.links.add(b.pos()); b.power.links.add(a.pos()); a.power.graph.addGraph(b.power.graph); }
function setup(){ if(on) return; let W=Vars.world; W.tiles.eachTile(t=>{ if(t.x>2&&t.y>2&&t.x<W.width()-2&&t.y<W.height()-2&&!(t.block() instanceof CoreBlock)){ t.setFloor(Blocks.stone); t.setOverlay(Blocks.air); t.setBlock(Blocks.air);} });
  let r=Vars.state.rules; r.waves=false; r.canGameOver=false; r.infiniteResources=false; Time.setDeltaProvider(()=>1);
  let core=M.core(), S=Items.copper; let c0=core.storageCapacity, vx=core.tileX()+3, vy=core.tileY(); let v=put(Blocks.vault,vx,vy); log("capacity "+core.block.name+" "+c0+" -> "+core.storageCapacity);
  core.items.set(Items.titanium,900); put(Blocks.unloader,vx+2,vy,0,Items.titanium); put(Blocks.conveyor,vx+3,vy,0); st.c=put(Blocks.container,vx+4,vy); // via belt
  put(Blocks.unloader,vx,vy+2,0,Items.titanium); st.d=put(Blocks.container,vx,vy+3); // unloader touching container
  let a=put(Blocks.impactReactor,60,60); st.a=a; put(Blocks.itemSource,63,60,0,Items.blastCompound); put(Blocks.liquidSource,63,61,0,Liquids.cryofluid); st.ps=put(Blocks.powerSource,58,60); 
  let n=put(Blocks.powerNode,57,64); st.n=n; on=true; }
Events.on(PlayEvent,e=>Time.runTask(60,()=>{ try{setup();}catch(x){log("ERR "+x+x.stack);} }));
Events.run(Trigger.update,()=>{ if(!on||inner) return; inner=true; for(let k=0;k<30;k++){ Vars.logic.update(); tk++; let a=st.a;
  if(tk==600) log("unloader->belt->container: "+st.c.items.get(Items.titanium)+"  unloader->container directly: "+st.d.items.get(Items.titanium));
  if([600,1800,3600,5400,7200].indexOf(tk)>=0) log("impact t="+tk/60+"s output "+Math.round(a.productionEfficiency*100)+"%");
  if(tk==9000){ log("before cut "+Math.round(a.productionEfficiency*100)+"%"); put(Blocks.powerVoid,58,60); }
  if(tk==9000+30||tk==9060||tk==9120) log("cut for "+(tk-9000)/60+"s -> "+Math.round(a.productionEfficiency*100)+"% eff "+a.efficiency.toFixed(2)+" power "+a.power.status.toFixed(2));
  if(tk==9060){ put(Blocks.powerSource,58,60); st.r=1; }
  if(st.r==1&&tk>9060&&a.productionEfficiency>0.9){ st.r=2; log("back above 90% after "+(tk-9060)/60+"s"); java.lang.System.exit(0);} if(tk>30000) java.lang.System.exit(0);
 } inner=false; });
