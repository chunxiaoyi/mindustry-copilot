package claudectl;
import arc.struct.*;
import arc.math.geom.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.ai.types.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import static mindustry.Vars.*;
class Cases extends Game{
    static void run(int i)throws Exception{
        switch(i){
            case 1->remove();
            case 2->post();
            case 3->cargo();
            case 4->drop();
            case 5->cross();
            case 6->cancel();
            case 7->human();
            case 8->crash();
            case 9->water();
            case 10->aim();
            case 11->grant();
            case 12->money();
            case 13->power();
            case 14->chat();
            case 15->link();
            case 16->handover();
            case 17->mix();
        }
    }
    static void remove()throws Exception{
        for(String m:new String[]{"own","same","rejoin","map","wall","turned","queued"}){
            fresh();Building b=put(Blocks.conveyor,27,22,0);SessionWire.take(b,"douse");
            CrewWire c=new CrewWire();c.plan(new BuildPlan(27,22),"douse");
            if(m.equals("queued"))c.start();
            Building other=switch(m){
                case "wall","queued" -> put(Blocks.copperWall,27,22,0);
                case "turned" -> {b.rotation=1;yield b;}
                default -> switchAt(b,m);
            };
            c.start();boolean q=queued(27,22);ticks(220);
            boolean pos=m.equals("own");
            check("crew-"+m,pos,pos?world.build(27,22)==null:other.isValid()&&!q,"queued="+q+",intact="+other.isValid());
        }
        fresh();Building a=put(Blocks.conveyor,27,22,0),b=put(Blocks.copperWall,28,22,0);
        SessionWire.take(a,"cmd");b.lastAccessed="friend";CmdWire.runLine("remove 27,22 28,22");ticks(250);
        check("rectangle-friend",false,b.isValid(),b.isValid());
        fresh();a=put(Blocks.conveyor,27,22,0);SessionWire.take(a,"cmd");CmdWire.runLine("remove 27,22");ticks(200);
        check("single-owned",true,!a.isValid(),a.isValid());
    }
    static void post()throws Exception{
        for(String m:new String[]{"own","same","rejoin","map","edited"}){
            fresh();LogicBuild b=(LogicBuild)put(Blocks.microProcessor,36,18,0);
            SessionWire.take(b,"haul");HaulWire h=new HaulWire();h.post(b);
            boolean pos=m.equals("own");
            LogicBuild t=(LogicBuild)(m.equals("edited")?b:switchAt(b,m));
            if(m.equals("rejoin")||m.equals("map")){
                HaulWire.install(t,put(Blocks.duo,32,23,0)); h.post(null);
            }else if(!pos)t.updateCode("set human 1\nend");
            UnitTypes.flare.spawn(us,home.x,home.y-24);
            ticks(30);String before=t.code;h.poll();
            check(m,pos,pos?!before.equals(t.code):before.equals(t.code)&&h.writes==0,"writes="+h.writes+",changed="+!before.equals(t.code));
        }
    }
    static void cargo(){
        for(int i=-1;i<4;i++){
            fresh();boolean pos=i<0;
            state.rules.coreIncinerates=(i&1)>0;
            LogicBuild p=(LogicBuild)put(Blocks.logicProcessor,35,23,0);TurretBuild dst=(TurretBuild)put(Blocks.duo,32,23,0);
            home.items.set(Items.lead,home.storageCapacity);
            Unit u=UnitTypes.flare.spawn(us,home.x+24,home.y);
            if(!pos){u.addItem(Items.lead,6);u.flag=i>>1;u.lastCommanded="friend";}
            boolean free=HaulWire.free(u);
            HaulWire.install(p,dst);require(p.executor.instructions.length>0,"empty mlog");
            boolean grabbed=false,changed=false;int first=-1,lost=-1;
            for(int j=0;j<2400;j++){
                ticks(1);grabbed|=u.controller() instanceof LogicAI l&&l.controller==p;
                changed|=u.stack.amount!=6||u.item()!=Items.lead;
                if(first<0&&grabbed)first=j+1;if(lost<0&&changed&&!pos)lost=j+1;
            }
            check(pos?"empty":"lead-flag"+(i>>1)+"-burn"+(i&1),pos,pos?dst.totalAmmo>0:!grabbed&&!changed,
                  "first="+first+",changed="+lost+",lead="+home.items.get(Items.lead)+",stack="+u.stack.amount+",ammo="+dst.totalAmmo+",free="+free);
        }
    }
    static void drop(){
        for(int i=0;i<3;i++){
            fresh();me.set(i==1?40:304,160);me.addItem(Items.graphite,5);player.set(me.x,me.y);
            if(i==2)home.items.set(Items.graphite,home.storageCapacity);
            int n=home.items.get(Items.graphite);PilotWire.drop();ticks(20);int delta=home.items.get(Items.graphite)-n;
            check(new String[]{"near","far","full"}[i],i==0,i==0?delta==5:me.stack.amount==5&&delta==0,"stack="+me.stack.amount+",stored="+delta);
        }
    }
    static void cross()throws Exception{
        for(String m:life){
            fresh();state.rules.bannedBlocks.add(Blocks.itemBridge);
            for(int y=0;y<50;y++)put(Blocks.conveyor,30,y,1);
            Building b=world.build(30,22);SessionWire.take(b,"belt");
            Seq<BuildPlan> path=PlanWire.route();
            Building now=switchAt(b,m);
            if(m.equals("map"))for(int y=0;y<50;y++)if(y!=22)put(Blocks.conveyor,30,y,1);
            if(!path.isEmpty())PlanWire.commit(path);
            ticks(700);boolean pos=m.equals("own");
            check("route-"+m,pos,pos?world.tile(30,22).block()==Blocks.junction:now.isValid(),"n="+path.size+",cross="+world.tile(30,22).block());
        }
        fresh();for(int y=0;y<50;y++)put(Blocks.conveyor,30,y,1);
        state.rules.bannedBlocks.add(Blocks.itemBridge);
        Building other=world.build(30,22);other.lastAccessed="friend";
        PlanWire.commit(PlanWire.route());ticks(700);
        check("already-foreign",false,other.isValid(),world.tile(30,22).block());
        fresh();me.addBuild(new BuildPlan(31,24,0,Blocks.conveyor));PlanWire.build(31,24,1);ticks(200);
        check("manual",false,world.build(31,24)!=null&&world.build(31,24).rotation==0,world.build(31,24)==null?-1:world.build(31,24).rotation);
        fresh();PlanWire.build(31,24,1);ticks(160);
        check("new",true,world.build(31,24)!=null&&world.build(31,24).rotation==1,world.build(31,24)==null?-1:world.build(31,24).rotation);
    }
    static void cancel()throws Exception{
        for(boolean reset:new boolean[]{false,true}){
            fresh();LogicBuild p=(LogicBuild)put(Blocks.logicProcessor,35,23,0);
            TurretBuild dst=(TurretBuild)put(Blocks.duo,32,23,0);
            HaulWire.install(p,dst);SessionWire.take(p,"haul");
            HaulWire h=new HaulWire();h.post(p);h.end(reset);
            UnitTypes.flare.spawn(us,home.x+24,home.y);ticks(900);
            check(reset?"reset-running":"stop-running",false,dst.totalAmmo==0,"ammo="+dst.totalAmmo);
        }
        for(int i=0;i<3;i++){
            fresh();CrewWire c=new CrewWire();TurretBuild dst=(TurretBuild)put(Blocks.duo,31,23,0);
            c.supply(dst);c.start();
            if(i!=0)c.cancel(i==2);
            int before=home.items.get(Items.copper);PilotWire.serve();PilotWire.runJobs();
            int used=before-home.items.get(Items.copper);
            check("supply-"+i,i==0,i==0?used>0&&dst.totalAmmo>0:used==0&&dst.totalAmmo==0,"spent="+used+",ammo="+dst.totalAmmo);
        }
        for(int i=0;i<3;i++){
            fresh();CrewWire c=new CrewWire();me.addBuild(new BuildPlan(32,20,0,Blocks.conveyor));
            c.plan(new BuildPlan(28,20,0,Blocks.copperWall),"test");c.start();
            if(i!=0)c.cancel(i==2);ticks(260);
            boolean built=world.tile(28,20).block()==Blocks.copperWall,manual=world.tile(32,20).block()==Blocks.conveyor;
            check("work-"+i,i==0,manual&&(i==0?built:!built&&!c.held()),"built="+built+",manual="+manual+",held="+c.held());
        }
    }
    static void human(){
        for(int i=0;i<3;i++){
            fresh();Unit u=UnitTypes.flare.spawn(us,home.x,home.y+32);
            u.controller(new CommandAI());CommandAI ai=(CommandAI)u.controller();
            boolean got=i==2&&HerdWire.take(u);
            if(i!=0){ai.commandPosition(new Vec2(64,64));u.lastCommanded="friend";}
            if(i!=2)got=HerdWire.take(u);
            if(got)HerdWire.send(u);
            boolean there=ai.targetPos!=null&&ai.targetPos.epsilonEquals(i==0?400:64,i==0?240:64,1);
            check("order-"+i,i==0,there&&(i!=1||!got),"claim="+got+",target="+ai.targetPos);
        }
    }
    static void crash()throws Exception{
        fresh();LogicBuild p=(LogicBuild)put(Blocks.logicProcessor,35,23,0);
        TurretBuild dst=(TurretBuild)put(Blocks.duo,32,23,0);
        HaulWire.install(p,dst);SessionWire.take(p,"haul");
        HaulWire h=new HaulWire();h.post(p);AutoWire.trip(h);
        UnitTypes.flare.spawn(us,home.x+24,home.y);ticks(900);
        check("tripped-haul",false,dst.totalAmmo==0,"ammo="+dst.totalAmmo);
        for(boolean manual:new boolean[]{true,false}){
            fresh();Building b=put(Blocks.mechanicalDrill,30,20,0);
            int calls=AutoWire.fault(b,manual);
            check(manual?"stop":"trip",manual,calls>0&&b.enabled,"runs="+calls+",restored="+b.enabled);
        }
    }
    static void water()throws Exception{
        for(String m:new String[]{"own","reverse","same","map","rejoin","dry"}){
            fresh();FireWire guard=new FireWire();guard.request();
            Building mid=put(Blocks.conduit,29,22,0);SessionWire.take(mid,"fireguard");
            if(m.equals("reverse"))mid.rotation=2;
            else if(!m.equals("dry"))mid=switchAt(mid,m);
            put(Blocks.conduit,28,22,0);put(Blocks.conduit,30,22,0);
            Building dst=put(Blocks.wave,31,22,0);
            if(!m.equals("dry"))put(Blocks.liquidSource,27,22,0).configureAny(Liquids.water);
            ticks(150);boolean wet=dst.liquids.get(Liquids.water)>0,open=guard.pending();
            boolean pos=m.equals("own");
            boolean shouldFlow=!m.equals("dry")&&!m.equals("reverse");
            require(wet==shouldFlow,"unexpected water "+m+" "+wet);
            check(m,pos,(wet?!open:open)&&mid.isValid()&&mid.rotation==(m.equals("reverse")?2:0),"wet="+wet+",pending="+open);
        }
    }
    static void aim()throws Exception{
        for(String m:new String[]{"own","link","same","rejoin","map"}){
            fresh();TurretBuild t=(TurretBuild)put(Blocks.cyclone,31,23,0);SessionWire.take(t,"aim");
            ticks(5);AimWire a=new AimWire();a.ask();
            boolean pos=m.equals("own");boolean offered=a.offered();
            if(!m.equals("link"))t=(TurretBuild)switchAt(t,m);
            if(m.equals("link")){
                LogicBuild cpu=(LogicBuild)put(Blocks.microProcessor,37,23,0);
                cpu.configureAny(LogicBlock.compress("control shoot cyclone1 1 1 0 0\nend",Seq.with(new LogicBlock.LogicLink(-6,0,"cyclone1",true))));
                ticks(5);require(cpu.links.contains(l->l.valid&&l.x==31&&l.y==23),"friend did not link");
            }
            a.dispatch();ticks(700);int n=0;
            for(Building b:us.data().buildings)if(b instanceof LogicBuild cpu&&cpu.code.contains("control shoot")&&cpu.links.contains(l->l.valid&&l.x==31&&l.y==23))n++;
            check(m,pos,n==(pos||m.equals("link")?1:0),"offered="+offered+",controllers="+n);
        }
    }
    static void grant(){
        fresh();boolean[] ok=new JudgeWire().heart(false);check("fresh",true,ok[0],ok[0]);
        fresh();boolean[] bad=new JudgeWire().heart(true);
        check("lost",false,!bad[0]&&!bad[1]&&!bad[2],java.util.Arrays.toString(bad));
        fresh();boolean borrowed=new JudgeWire().reuse();check("reuse",false,!borrowed,borrowed);
    }
    static void money(){
        for(int used:new int[]{50,500}){
            fresh();int[] x=new JudgeWire().money(used);
            check("committed-"+used,used==50,(x[0]+used<=home.items.get(Items.copper))&&(used!=50||x[0]==500)&&x[1]>=x[0]+used&&x[1]<=600,"admitted="+x[0]+",reserved="+x[1]);
        }
    }
    static void power(){
        for(int i=0;i<3;i++){
            fresh();Building load=put(Blocks.powerNode,28,18,0);
            if(i!=1){
                Building gen=put(Blocks.powerSource,i==0?30:60,18,0);
                if(i==0&&!load.power.links.contains(gen.pos()))load.configureAny(gen.pos());
            }
            if(i==1){
                Building bat=put(Blocks.battery,29,18,0);bat.power.status=0f;
                if(load.power.graph!=bat.power.graph)load.configureAny(bat.pos());
            }
            ticks(12);
            float watts=load.power.graph.getPowerProduced()*60,stored=load.power.graph.getBatteryStored();
            require((watts>0)==(i==0),"power graph "+i+" "+watts);
            boolean go=new JudgeWire().power();
            check("grid-"+i,i==0,go==(i==0),"local="+watts+",stored="+stored+",go="+go);
        }
    }
    static void chat(){
        fresh();var saved=net;int cap=mindustry.net.Administration.Config.chatSpamLimit.num();
        for(boolean pos:new boolean[]{true,false}){
            CmdWire.Recorder r=new CmdWire.Recorder();net=r;
            try{for(int i=0;i<(pos?1:4);i++)CmdWire.say(pos?"hello":"x".repeat(maxTextLength*6));}
            finally{net=saved;}
            int n=0,over=0;String first="";arc.util.Ratekeeper gate=new arc.util.Ratekeeper();
            for(Object p:r.packets)if(p instanceof SendChatMessageCallPacket c){
                if(n++==0)first=c.message;
                if(!gate.allow(2000,cap))over++;
            }
            check(pos?"short":"burst",pos,pos?n==1&&first.equals("hello"):over==0,"packets="+n+",over="+over+",limit="+cap);
        }
    }
    static void link(){
        for(int i=1;i<=2;i++){
            fresh();Building a=put(Blocks.powerNode,28,18,0),b=put(Blocks.powerNode,32,18,0);
            if(a.power.links.contains(b.pos()))a.configureAny(b.pos());
            require(!a.power.links.contains(b.pos()),"already connected");
            var saved=net;CmdWire.Recorder r=new CmdWire.Recorder();net=r;
            try{for(int j=0;j<i;j++)CmdWire.runLine("link 28,18 32,18");}
            finally{net=saved;}
            boolean local=a.power.links.contains(b.pos());
            // tileConfig already changed the client. Replay against a separate, unlinked initial state.
            fresh();a=put(Blocks.powerNode,28,18,0);b=put(Blocks.powerNode,32,18,0);
            if(a.power.links.contains(b.pos()))a.configureAny(b.pos());
            int n=0;
            for(Object p:r.packets)if(p instanceof TileConfigCallPacket k){a.configureAny(k.value);n++;}
            boolean ok=a.power.links.contains(b.pos())&&b.power.links.contains(a.pos())&&a.power.graph==b.power.graph;
            check("requests-"+i,i==1,ok&&local&&n==1,"packets="+n+",local="+local+",connected="+ok);
        }
    }
    static void handover(){
        for(boolean pos:new boolean[]{true,false}){
            fresh();me.addItem(Items.graphite,5);int before=home.items.get(Items.graphite);
            var saved=net;CmdWire.Recorder r=new CmdWire.Recorder();if(!pos)net=r;
            PilotWire.deliver(home);int end=-1;
            try{for(int t=1;t<=90;t++)if(PilotWire.step()){end=t;break;}}
            finally{net=saved;}
            int delta=home.items.get(Items.graphite)-before;
            check(pos?"actual":"no-ack",pos,pos?end>0&&delta==5&&me.stack.amount==0:delta==0&&me.stack.amount==5&&(end<0||PilotWire.failed()),
                "finished="+end+",delta="+delta+",stack="+me.stack.amount+",requests="+r.packets.size);
        }
        fresh();Building src=put(Blocks.container,29,23,0);TurretBuild dst=(TurretBuild)put(Blocks.duo,32,23,0);
        PilotWire.pair(src,dst);PilotWire.step();me.addItem(Items.graphite,3);PilotWire.runJobs();
        check("failed-take",false,me.stack.amount==3&&dst.totalAmmo==0,"stack="+me.stack.amount+",ammo="+dst.totalAmmo);
    }
    static void mix(){
        for(int i=0;i<4;i++){
            fresh();boolean pos=i%2==0;
            // A copper line feeds a duo. The side line is missing its last tile.
            Building main=put(Blocks.conveyor,30,22,0),tail=put(Blocks.conveyor,31,22,0);
            TurretBuild dst=(TurretBuild)put(Blocks.duo,32,22,0);
            Building side=put(Blocks.conveyor,30,20,1);
            put(Blocks.copperWall,27,23,0);
            main.handleStack(Items.copper,1,me);side.handleStack(pos?Items.copper:Items.lead,1,me);
            String log="";
            if(i<2)log=CmdWire.runLine("build conveyor 30,21 "+(pos?"":"27,23 ")+"1");
            else{CrewWire c=new CrewWire();c.plan(new BuildPlan(30,21,1,Blocks.conveyor),"belt");c.start();}
            boolean queued=queued(30,21);
            ticks(240);
            int jam=main.items.get(Items.lead)+tail.items.get(Items.lead);
            check((i<2?"cmd-":"crew-")+(pos?"same":"mixed"),pos,pos?side.items.empty()&&dst.totalAmmo>0:jam==0&&side.items.get(Items.lead)==1,
                "queued="+queued+",strayLead="+jam+",ammo="+dst.totalAmmo+",reported="+log.contains("lead"));
        }
    }

}
