"""Validate an assembled arena mod in a fresh, offline v160.9 world."""

import argparse
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parents[2]


def check_shelf(mod):
    public = ROOT / "data/blueprints/library"
    expected = {"shelf/" + p.name: p.read_bytes() for p in public.glob("*.msch")}
    with zipfile.ZipFile(mod) as archive:
        names = archive.namelist()
        assets = [name for name in names if name.lower().endswith((".msch", ".msav"))]
        if sorted(assets) != sorted(expected) or any(archive.read(k) != v for k, v in expected.items()):
            raise ValueError("Map or blueprint inventory differs from the public shelf")
        print("Build", archive.read("build.txt").decode().strip(), "public designs", len(assets), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server", type=Path, default=ROOT / "vendor/server-release.jar")
    parser.add_argument("--mod", type=Path, default=ROOT / "build/server/claude-control.jar")
    parser.add_argument("--catalog", type=Path, help="Optional local directory of private schematics")
    parser.add_argument("--snapshots", type=Path, help="Optional local 05 saves, 01.msav to 09.msav")
    parser.add_argument("--fuel", type=Path, help="Local startup designs for the intake replay")
    parser.add_argument("--coast", type=Path, help="Optional private 05 coast incident save")
    parser.add_argument("--pier81", type=Path, help="Private 8.1 pier observations 01 and 02")
    parser.add_argument("--pier", type=Path, help="Optional private 06 saves, 01.msav to 05.msav")
    parser.add_argument("--industry", type=Path, help="Local production designs for the steam station replay")
    args = parser.parse_args()
    check_shelf(args.mod)
    if args.catalog and not args.catalog.is_dir():
        parser.error("Catalog directory not found")
    with tempfile.TemporaryDirectory(prefix="copilot-check-") as folder:
        cp = os.pathsep.join([str(args.server.resolve(strict=True)), str(args.mod.resolve(strict=True)), folder])
        checks = {"BenchSeatCheck": [], "DefenseCheck": [], "GuardUpgradeCheck": [], "DepotCheck": [], "DrillUpgradeCheck": [], "CoolingCheck": [],
                  "RuinCoverageCheck": [], "WallRuinCheck": [], "HeavyRuinCheck": [],
                  "DefenseSupplyCheck": [], "DefenseSafetyCheck": [], "DefenseAssessmentCheck": [],
                  "FireBudgetCheck": [], "LegacySurveyCheck": [], "NavalExposureCheck": [],
                  "FuelSeatCheck": [], "AuraDutyCheck": [], "StrategyWindowCheck": [], "IndustryTimingCheck": [], "GunInvestmentCheck": [], "AmmoEnduranceCheck": [], "DeliveryRetryCheck": [],
                  "ProductionBudgetCheck": [], "ProductionLedgerCheck": [], "ProductionLoadCheck": [], "WorldForecastCheck": [],
                  "ElectricPostCheck": [], "TerritoryCheck": [], "SpawnContainmentCheck": [],
                  "HaulDemandCheck": [], "FlightCheck": [], "UnitDirectorCheck": [],
                  "SupplyNetworkCheck": [], "SupplyRecoveryCheck": [], "LineUpgradeCheck": [], "SupplyMeterCheck": [],
                  "SupplyPlanCheck": [], "SeatCapacityCheck": [], "SeatYieldCheck": [],
                  "HandMiningCheck": [], "SwarmDispatchCheck": [], "SharedBuildCheck": [], "SharedSalvageCheck": []}
        if args.fuel:
            checks["StrategyCheck"] = []
            if args.catalog:
                checks["OilFeedstockCheck"] = []
        if args.snapshots:
            if not args.fuel or not args.catalog:
                parser.error("--snapshots requires --catalog and --fuel")
            checks.update(DepotCheck=[1, 2, 8], CoolingCheck=[1, 2], OilSupplyCheck=[2, 3],
                          IndustryReplayCheck=[6], OutpostCheck=[7, 9], SiteReplayCheck=[4, 5, 7])
        if args.coast:
            checks["RearGuardCheck"] = []
        pier = dict(StationGridCheck=[1], BuilderCommissionCheck=[1], AuraScreenCheck=[1, 2], BatterySupplyCheck=[3, 4], DefenseSafetyCheck=[1],
                    SeaLaneCheck=[1, 5], BoothTraceCheck=[2], WallContinuityCheck=[1], RuinMapCheck=[1,2,3,4,5])
        if args.pier:
            if not args.industry:
                parser.error("--pier requires --industry")
            checks.update(pier)
        else:
            checks.update(AuraScreenCheck=[], SeaLaneCheck=[], BoothTraceCheck=[], WallContinuityCheck=[])
        current = dict(CoastalFeedCheck=[1], OilCommissionCheck=[2])
        if args.pier81:
            if not args.fuel:
                parser.error("--pier81 requires --fuel")
            checks.update(current)
        else:
            checks["CoastalFeedCheck"] = []
        sources = [str(Path(__file__).resolve().with_name(name + ".java")) for name in checks]
        subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-cp", cp,
                        "-d", folder, *sources], check=True, cwd=folder)
        args_java = ["java", "--enable-native-access=ALL-UNNAMED",
                     "-Dfile.encoding=UTF-8", "-Dclaudectl.localPlanning=true"]
        if args.catalog:
            args_java.append("-Dclaudectl.catalog=" + str(args.catalog.resolve()))
        if args.fuel:
            args_java.append("-Dclaudectl.localFuel=" + str(args.fuel.resolve(strict=True)))
        if args.industry:
            args_java.append("-Dclaudectl.localIndustry=" + str(args.industry.resolve(strict=True)))
        for name, saves in checks.items():
            base = args.pier81 if name in current else args.pier if name in pier else args.snapshots
            files = [str((base / f"{n:02d}.msav").resolve(strict=True)) for n in saves]
            if name == "RearGuardCheck":
                files.append(str(args.coast.resolve(strict=True)))
            print(name, flush=True)
            switches = {"OilCommissionCheck": "richOpening", "FlightCheck": "haltFlight",
                        "BuilderCommissionCheck": "builderHighStock", "BoothTraceCheck": "booth",
                        "AuraDutyCheck": "reconstructorDuty", "DeliveryRetryCheck": "deliveryB", "AmmoEnduranceCheck": "supplyD"}
            if name == "IndustryTimingCheck":
                # New JVM per switch. An unset property must exercise development defaults.
                for disable in ("", "investmentA", "deliveryB", "batteryC", "supplyD",
                                "firstSupply", "factoryAccess", "industrialWindow", "partialSupply", "siliconStart", "reconstructorDuty"):
                    work = Path(folder) / (name+"-"+(disable or "default"))
                    work.mkdir()
                    override = ["-Dclaudectl." + disable + "=false"] if disable else []
                    print("  disabled", disable or "none", flush=True)
                    subprocess.run([*args_java, "-Djava.io.tmpdir=" + str(work), "-Duser.home=" + str(work),
                                    *override, "-cp", cp, "claudectl." + name],
                                   cwd=work, timeout=120, check=True)
                continue
            for mode in (["false", "true"] if name in switches else ["false"]):
                work = Path(folder) / (name+"-"+mode)
                work.mkdir()
                subprocess.run([*args_java, "-Djava.io.tmpdir=" + str(work), "-Duser.home=" + str(work),
                                "-Dclaudectl." + switches.get(name, "booth") + "=" + mode,
                                "-cp", cp, "claudectl." + name, *files],
                               cwd=work, timeout=120, check=True)


if __name__ == "__main__":
    main()
