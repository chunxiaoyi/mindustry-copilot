#!/bin/sh
W=1 ~/net/srv.sh "js for(var i=0;i<${1:-14};i++){var u=(i%7==0?UnitTypes.fortress:i%3==0?UnitTypes.mace:UnitTypes.dagger).create(Team.crux);u.set((128+i%4*2)*8,(98+i%5)*8);u.add()};Groups.unit.size()"
