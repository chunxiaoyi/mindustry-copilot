import industry.OfflineCrew;
import mindustry.gen.*;
import static mindustry.Vars.*;
import static java.util.Objects.requireNonNull;

final class WatchChecks {
    static int first, next, chosen;
    static String stock;
    static void expect(boolean ok,String name){if(!ok)throw new IllegalStateException(name);}
    static void send(String s,Player p){netServer.clientCommands.handleMessage(s,requireNonNull(p));}
    static void verify(SpectatorHost h){
        expect(Groups.player.count(OfflineCrew::owns)==h.seats && Groups.unit.count(u->h.pilots.contains(u.getPlayer()))==h.seats,"roster");
        expect(!Groups.unit.contains(u->h.guests.contains(u.getPlayer())),"observer unit");
        for(var p:h.guests)expect(p.dead()&&!p.admin,"observer spawned or elevated");
        Player p=h.guests.stream().findFirst().orElse(null);
        switch(h.frames){
            case 50 -> {first=h.slot;stock=LiveDesk.stocks();next=h.next();}
            case 200 -> expect(state.tick==0 && h.guests.size()==1,"countdown");
            case 560 -> {
                for(String s:new String[]{"/drill","/core","/factory","/why","/swarm","/speed 0"})send(s,p);
                expect(state.isPaused() && h.completed>0 && state.tick>300,"pause");
                SpectatorHost.memory.leave();
            }
            case 585 -> {expect(h.guests.isEmpty()&&state.isPaused(),"empty");SpectatorHost.memory.join();}
            case 600 -> {
                expect(state.isPaused() && h.guests.size()==1,"rejoin");
                send("/speed 1",p);
            }
            case 1100 -> {
                expect(!state.isPaused()&&state.tick>790&&h.completed>0,"resume");
                var b=state.rules.defaultTeam.core();
                p.con.viewX=b.x;p.con.viewY=b.y;
                send("/bug",p);expect(state.isPaused() && h.notes.author==p,"note pause");
                send("/bug 观战自检",p);expect(h.notes.done==1&&!state.isPaused(),"note save");
                send("/swarm 1",p);
            }
            case 1102 -> {expect(h.seats==1,"resize small");send("/swarm it",p);}
            case 1105 -> {expect(h.seats==28,"resize up");send("/speed ++",p);expect(h.speed==3,"speed");send("/again",p);}
            case 1110 -> {
                expect(h.round==2&&h.slot==first&&state.tick==0&&h.completed==0&&stock.equals(LiveDesk.stocks()),"fresh restart");
                expect(h.seats==SpectatorHost.originalSeats && !h.auto && p.isAdded(),"seat reset");
                send("/to 1",p);
            }
            case 1115 -> {
                expect(state.isPaused()&&state.tick==60,"seek");
                send("/maps",p);send("/map 9999",p);expect(h.requested==0,"invalid map");
                send("/map",p);
                var menu=requireNonNull(SpectatorHost.memory.menu);
                expect(menu.menuId==h.picker && menu.options.length>1,"menu packet");
                mindustry.ui.Menus.menuChoose(p,menu.menuId,menu.options.length-1+2);
                var page=requireNonNull(SpectatorHost.memory.menu);
                expect(page!=menu && !page.title.equals(menu.title),"next page");
                mindustry.ui.Menus.menuChoose(p,page.menuId,page.options.length-1+1);
                expect(h.requested==0 && h.mapPages.isEmpty(),"close menu");
                send("/next",p);
            }
            case 1120 -> {expect(h.slot==next&&h.round==3&&state.tick==0,"next");send("/map "+first,p);}
            case 1125 -> {
                expect(h.slot==first&&h.round==4,"direct map");
                send("/map",p);
                var menu=requireNonNull(SpectatorHost.memory.menu);
                int row=menu.options[0][0].contains("当前") && menu.options.length>2?1:0;
                chosen=new java.util.ArrayList<>(h.maps.keySet()).get(h.mapPages.get(p)*SpectatorHost.pageSize+row);
                expect(menu.options[row][0].contains(Integer.toString(chosen)),"displayed slot");
                mindustry.ui.Menus.menuChoose(p,menu.menuId,row);
            }
            case 1130 -> {
                expect(h.slot==chosen && h.round==5 && h.mapPages.isEmpty(),"menu selection");
                send("/map "+first,p);
            }
            case 1135 -> {expect(h.slot==first&&h.round==6,"return");send("/back 2",p);}
            case 1330 -> {
                expect(h.round==7&&state.isPaused()&&state.tick==120&&h.guests.size()==1,"back");
                send("/speed 1",p);
            }
            case 1620 -> {
                // /back 2 paused on tick 120. Exactly 290 single-speed frames since resume.
                expect(state.tick==410&&h.completed>0,"restart works");
                System.out.println("PASS spectator join/pause/leave/rejoin; feedback, resize, speed, again, next, map command + native menu, back, to and fresh construction, pilots="+h.seats);
                System.exit(0);
            }
        }
    }
}
