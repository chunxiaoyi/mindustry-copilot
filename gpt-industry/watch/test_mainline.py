"""Fail-closed checks using isolated, synthetic launch data."""
import unittest
from tempfile import TemporaryDirectory
from pathlib import Path
from unittest.mock import patch
import mainline
from local import OUT, digest, read, save


class MainlineTest(unittest.TestCase):
    def setUp(self):
        OUT.mkdir(parents=True,exist_ok=True)
        tmp=TemporaryDirectory(dir=OUT)
        self.addCleanup(tmp.cleanup)
        self.d=Path(tmp.name)
        self.pointer=self.d/'latest.json'
        save(self.pointer,dict(previous=True))
        jar=self.d/'gpt-industry.jar'
        jar.write_bytes(b'sample')
        self.launch=dict(batch='library-20000101-000000-000001',mod='mod-20000101-000000-000002',
                         slot=1,seats=2,seed=7,physics_seed=9,map_sha='map',
                         sha256={jar.name:digest(jar)})
        save(self.d/'launch.json',self.launch)
        self.selection=dict(self.launch,schema=1,sha256={**self.launch['sha256'],'lab.jar':'lab'})
        (self.d/'smoke').mkdir()
        (self.d/'smoke/test.log').write_text('PASS simulated',encoding='utf8')

    def select(self):
        mainline.replace_after_smoke(self.selection,self.d,self.pointer)

    def test_no_fallback(self):
        with self.assertRaises(FileNotFoundError):
            mainline.resolve(self.d/'missing.json')

    def test_smoke_failure_preserves_previous(self):
        (self.d/'smoke/test.log').write_text('failed',encoding='utf8')
        with self.assertRaises(ValueError):
            self.select()
        self.assertEqual(read(self.pointer),dict(previous=True))

    def test_changed_bundle(self):
        (self.d/'gpt-industry.jar').write_bytes(b'changed')
        with self.assertRaises(ValueError):
            self.select()
        self.assertEqual(read(self.pointer),dict(previous=True))

    def test_selection_and_changed_archive(self):
        with patch.object(mainline,'inspect',return_value=self.selection):
            self.select()
            self.assertEqual(mainline.resolve(self.pointer),self.selection)
        with patch.object(mainline,'inspect',return_value=dict(self.selection,slot=2)):
            with self.assertRaises(ValueError):
                mainline.resolve(self.pointer)
            with self.assertRaises(ValueError):
                self.select()
        self.assertEqual(read(self.pointer),self.selection)

    def test_refuse_foreign_path(self):
        with self.assertRaises(ValueError):
            mainline.inspect('../library-20000101-000000-000001',self.launch['mod'],34)
