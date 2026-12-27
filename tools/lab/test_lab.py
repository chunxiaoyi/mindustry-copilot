"""Run with python -B -X utf8 tools/lab/test_lab.py. No running game or real watch files needed."""
import os
from pathlib import Path
import tempfile
import time
import unittest
import uuid
import zipfile
from feedback import append, encoded, evaluate, freeze, load, record, scan, listing
from runner import task_spec, summarize, verdict, incident
import scenario
from report import pair

# Small synthetic fixtures exercise the archive boundary, not real screenshot acquisition.
IMAGE = b"\x89PNG\r\n\x1a\n" + b"IEND\xaeB\x60\x82"


class InboxTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(dir=Path.cwd())
        self.addCleanup(self.tmp.cleanup)
        self.out=Path(self.tmp.name)
        self.folder=self.out/"观战-GPT-协作08.1/问题"
        self.folder.mkdir(parents=True)
        self.root=self.out/"测试系统"

    def make(self,n=1,txt="墙",pic=True,run="demo",token=None):
        token=token or str(uuid.uuid4())
        m=record("mark",dict(run_id=run, mark_id=token,release="协作08.1",
            number=n,tick=55,tile=[1,7],note=txt,note_state="text"),"player","observer","mark-"+token)
        path=self.folder/f"协作08.1-{n:02d}-图.zip"
        with zipfile.ZipFile(path,"w") as z:
            z.writestr("mark.json",encoded(m))
            z.writestr("note.txt",txt)
            z.writestr("save.msav","demo")
            if pic:
                z.writestr("shot.png",IMAGE)
        return path,m

    def test_repeat_restart_and_wrong_file(self):
        self.make(11)
        original,m=self.make(2)
        (self.folder/"another.zip").write_bytes(original.read_bytes())
        (self.folder/"ignore.part").write_bytes(b"unfinished")
        (self.folder/"bad.zip").write_bytes(b"bad")
        out=scan(self.out)
        self.assertEqual(len(out["errors"]),1)
        self.assertEqual([e["number"] for e in out["entries"]],[2,11])
        self.assertEqual(len(out["entries"][0]["sources"]),2)
        (self.root/"inbox/index.json").unlink()
        self.assertEqual(scan(self.out),out)
        self.make(2,"不同内容",token=m["data"]["mark_id"])
        self.assertEqual(len(scan(self.out)["errors"]),2)

    def test_legacy_number_and_history(self):
        path=self.folder/"问题.zip"
        for i in (1,2):
            with zipfile.ZipFile(path,"w") as z:
                z.writestr("协作06-12-图.txt",f"留言{i}\n\nseed 1\npointed at 2,3")
            rows=scan(self.out,baseline=True)["entries"]
            self.assertEqual(len(rows),i)
            self.assertEqual(rows[-1]["number"],12)
            self.assertEqual(rows[-1]["state"],"history")
        self.assertEqual(len(scan(self.out)["entries"]),2)

    def test_recover_after_exit(self):
        path,m=self.make(pic=False)
        path.unlink()
        raw=path.with_suffix(".json")
        raw.write_bytes(encoded(m))
        os.utime(raw,(time.time()-10,)*2)
        path.with_suffix(".txt").write_text("note")
        row,=scan(self.out)["entries"]
        self.assertEqual(set(row["missing"]),{"msav","png"})
        self.make(token=m["data"]["mark_id"])
        row,=scan(self.out)["entries"]
        self.assertFalse(row["missing"])

    def test_late_review_and_correction(self):
        cache={}
        _,m=self.make(pic=False)
        row,=scan(self.out,cache=cache)["entries"]
        self.assertEqual(row["missing"],["png"])
        batch=freeze(self.root,[row])
        ids=dict(run_id=row["run_id"],mark_id=row["mark_id"])
        data=dict(**ids,batch_id=batch["record_id"],delivery="shared",observed=["供弹带空"],
                  interpretation="断供待查",unknowns=["库存"],refs=[row["mark_ref"],row["evidence_ref"]])
        review=append(self.root,"review",data)
        self.assertEqual(listing(self.root)[0]["state"],"reviewed")
        (self.folder/(ids["mark_id"]+".png")).write_bytes(IMAGE)
        revised,=scan(self.out,cache=cache)["entries"]
        self.assertFalse(revised["missing"])
        self.assertNotEqual(row["evidence_ref"],revised["evidence_ref"])
        self.assertEqual(revised["state"],"recheck")
        append(self.root,"correction",dict(**ids,text="我说的是厂址",target_id=review["record_id"]))
        self.assertEqual(load(self.root/row["folder"]/"mark.json"),m)
        self.assertEqual(len(list((self.root/row["folder"]).glob("history/*.json"))),2)

    def test_bad_paths_and_unknown_schema(self):
        self.make(run="../outside")
        with zipfile.ZipFile(self.folder/"unsafe.zip","w") as z:
            z.writestr("../escape.txt",b"bad")
        self.assertEqual(len(scan(self.out)["errors"]),2)
        self.assertFalse((self.out/"escape.txt").exists())
        self.assertFalse(listing(self.root))

    def test_numeric_check_limits(self):
        self.make()
        row,=scan(self.out)["entries"]
        marks=[row["mark_ref"]]
        append(self.root,"case",dict(case_id="test",marks=marks,game_history=[],review_history=[],
                                      alternatives=[],refs=marks))
        check=append(self.root,"check",dict(case_id="test",marks=marks,window="terminal",
                     conditions={"map":"Fork"},expected={"built":[">=",4]},side_effects="unknown"))
        for k,group,value,expected in [("a","benchmark",3,"fail"),("b","benchmark",5,"pass"),
                                      ("c","invalid",6,"unknown"),("d","benchmark",None,"unknown")]:
            folder=self.root/"runs"/k
            folder.mkdir(parents=True)
            (folder/"verdict.json").write_bytes(encoded(record("verdict",dict(
                eligibility=group,task={"map":"Fork"},raw={"built":value},run_id=k))))
            req=dict(run_id=k,case_id="test",role="candidate",check_id=check["record_id"],covered_marks=marks)
            self.assertEqual(evaluate(self.root,req)["data"]["status"],expected)

    def test_automated_issue_can_be_retested_without_faking_player_marks(self):
        v=dict(run_id="auto",task_id="test",outcome="LOSS",map_digest="sample",
               reasons=[],eligibility="benchmark",task={"map":"Fork"},raw={"built":5})
        home=self.root/"runs/auto"
        incident(home,v)
        (home/"verdict.json").write_bytes(encoded(record("verdict",v)))
        refs=dict(case_id="machine",marks=[],incident_refs=["incident-auto"])
        append(self.root,"case",dict(**refs,game_history=[],review_history=[],alternatives=[],refs=[]))
        check=append(self.root,"check",dict(**refs,window="terminal",conditions={"map":"Fork"},
                                          expected={"built":[">=",4]},side_effects="unknown"))
        req=dict(run_id="auto",case_id="machine",role="baseline",check_id=check["record_id"],
                 covered_marks=[],covered_incidents=["incident-auto"])
        self.assertEqual(evaluate(self.root,req)["data"]["status"],"pass")
        self.assertEqual(listing(self.root),[])
        with self.assertRaises(ValueError):
            evaluate(self.root,{**req,"covered_incidents":["incident-other"]})

    def test_wrong_map_bytes_rejected_before_start(self):
        name="cm"+"1"*16
        (self.out/(name+".msav")).write_bytes(b"same name, different bytes")
        task=dict(map=name,identity=dict(source="community",sha256="1"*64,map_id="demo"))
        with self.assertRaisesRegex(ValueError,"checksum"):
            scenario.material(task,None,dict(maps=str(self.out)))


class ScoresTest(unittest.TestCase):
    def setUp(self):
        self.task=task_spec({"map":"Fork","seed":1100,"id":"test"})
        self.good=dict(result="win",map="Fork",mode="survival",seed=1100,plays="solo",swarmAuto=False,
             copilots=1,swarmPeak=1,pilotConnected=True,errors=0,pilotFlown=10,winWave=30,
             simulationClock=True,localActions=True,autoActive=True,enabled="solo",moduleRounds="solo=40",
             localPlanning=True,infiniteResources=False,visited=False,touched=False,benchBooth=False,
             swarmChanged=False,seatHistory=[dict(seat=1,start=0,end=60,flown=10,lives=1,exit="end")])

    def test_eligibility(self):
        for data, expected in [({},"benchmark"),({"visited":True},"observation"),
                ({"touched":True},"invalid"),({"result":"time"},"timeout"),({"seed":1111},"invalid"),
                ({"moduleRounds":"solo=0"},"invalid"),({"seatHistory":[]},"invalid"),
                ({"swarmPeak":2},"invalid"),({"errors":1},"invalid"),({"pilotFlown":0},"invalid"),
                ({"infiniteResources":True},"invalid"),({"winWave":2},"invalid")]:
            self.assertEqual(verdict({**self.good,**data},self.task)["eligibility"],expected)

    def test_seat_budget(self):
        for request in (9,28,65,127,"it"):
            self.assertEqual(task_spec({**self.task,"swarm":request})["swarm"],request)
        for request in (True,0,-2,"28",2**31):
            with self.assertRaises(ValueError):
                task_spec({**self.task,"swarm":request})
        for update in (dict(capacityLimited=True),
                       dict(seatHistory=[*self.good["seatHistory"],dict(seat=2,start=0,end=5,
                            flown=0,lives=1,exit="capacity")])):
            self.assertEqual(verdict({**self.good,**update},self.task)["eligibility"],"diagnostic")

    def test_missing_terminal_and_retry(self):
        failed=verdict({},self.task,["process_crash"])
        win=verdict(self.good,self.task)
        self.assertIsNone(summarize([[failed]])["counts"]["win_rate"])
        stats=summarize([[failed,win],[failed]])["counts"]
        self.assertEqual((stats["tasks"],stats["attempts"],stats["valid"],stats["wins"]),(2,3,1,1))
        self.assertEqual(stats["exceptions"],{"process_crash":2})

    def test_reject_ambiguous_task(self):
        for extra in ({"swarm":0},{"id":"../x"},{"map":"Fork\nmap Other"},{"seed":-1},{"unknown":True}):
            with self.assertRaises(ValueError):
                task_spec({**self.task,**extra})

    def test_profile_and_mode(self):
        t=task_spec(dict(id="trial",map="Fork",seed=1001,plays="solo+power+econ",flags={"supplyD":False}))
        cfg=scenario.switches(t,{"trace":True})
        self.assertTrue(cfg["processorPower"] and cfg["localPlanning"] and cfg["industryTrace"])
        self.assertFalse(cfg["supplyD"])
        self.assertFalse(scenario.switches(self.task,{})["processorPower"])
        for extra in (dict(mode="attack",test=True,win=0),dict(mode="survival",win=0),
                      dict(flags={"supplyD":"false"}),dict(flags={"processorPower":True})):
            with self.assertRaises(ValueError):
                task_spec({**t,**extra})

    def test_no_pooled_win_rate_for_mixed_seats_or_modes(self):
        win=dict(eligibility="benchmark",outcome="WIN",reasons=[],task=self.task)
        timeout=dict(eligibility="diagnostic",outcome="TIMEOUT",reasons=[],task=dict(self.task,swarm=28))
        report=summarize([[win],[timeout]])
        self.assertEqual(len(report["strata"]),2)
        self.assertIsNone(report["counts"]["win_rate"])
        self.assertEqual(report["counts"]["outcomes"],{"WIN":1,"TIMEOUT":1})

    def test_pairing_requires_common_scenario_and_valid_results(self):
        row=dict(task_id="a",task=self.task,eligibility="benchmark",raw=self.good,workers=1,
                 rule_version=2,map_digest="sample")
        baseline=dict(attempts=[row])
        for changes,reason in [({"workers":2},"different conditions"),
                ({"task":dict(self.task,seed=1101)},"different conditions"),
                ({"map_digest":"other"},"different conditions"),
                ({"eligibility":"invalid"},"outside benchmark")]:
            self.assertEqual(list(pair(baseline,dict(attempts=[{**row,**changes}]))),[("a",reason)])
        self.assertIn("result=win->win",list(pair(baseline,baseline))[0][1])
        self.assertEqual(list(pair(baseline,dict(attempts=[]))),[("a","missing task")])


if __name__=="__main__":
    unittest.main(verbosity=2)
