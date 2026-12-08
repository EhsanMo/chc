import { classProfile, clientProfiles, fmt3 } from "../classProfile.js";
import { makeAudit } from "./fixtures.js";
import type { IdcRow, SgcProfile, VolatilityRow } from "../../types/contract.gen.js";

const FOO = "com.example.pkgA.Foo";
const BAR = "com.example.pkgB.Bar";

const idc = (clientFqn: string, value: number | null): IdcRow => ({
  clientFqn, outDegree: 2, idc: value, idcUnweighted: null, idcShield: null, idcCounterfactual: null,
  idcDecoupling: null, idcAbsorbed: null, idcUsage: null, idcNet: null,
});

const sgc = (clientFqn: string): SgcProfile => ({
  clientFqn, outDegree: 2, counts: [1, 0, 0, 0, 1], meanGrade: 3, unstableShare: 0.5, severeShare: 0, maxGrade: 5, maxGradeLetter: "E",
});

const vol = (fqn: string): VolatilityRow => ({ fqn, interfaceChanging: 4, touching: 9, vHat: 0.25 });

test("clientProfiles joins idc and sgc on clientFqn and keeps a client with only one side", () => {
  const audit = makeAudit({ idc: [idc(FOO, 0.5), idc(BAR, null)], sgc: [sgc(FOO)] });
  const profiles = clientProfiles(audit);
  expect(profiles.size).toBe(2);
  expect(profiles.get(FOO)?.idc?.idc).toBe(0.5);
  expect(profiles.get(FOO)?.sgc?.maxGradeLetter).toBe("E");
  expect(profiles.get(BAR)?.sgc).toBeUndefined();
});

test("classProfile returns the client rows for a class and its volatility row by fqn", () => {
  const audit = makeAudit({ idc: [idc(FOO, 0.5)], sgc: [sgc(FOO)], volatility: [vol(FOO)] });
  const profile = classProfile(audit, FOO);
  expect(profile.idc?.idc).toBe(0.5);
  expect(profile.sgc?.counts).toEqual([1, 0, 0, 0, 1]);
  expect(profile.volatility?.vHat).toBe(0.25);
});

test("classProfile leaves a part undefined when the audit has no row for the class", () => {
  const audit = makeAudit({ idc: [idc(FOO, 0.5)], volatility: [vol(BAR)] });
  const profile = classProfile(audit, BAR);
  expect(profile.idc).toBeUndefined();
  expect(profile.sgc).toBeUndefined();
  expect(profile.volatility?.fqn).toBe(BAR);
  expect(classProfile(audit, "com.example.Missing")).toEqual({ idc: undefined, sgc: undefined, volatility: undefined });
});

test("fmt3 prints three decimals and a dash for a missing value", () => {
  expect(fmt3(0.5)).toBe("0.500");
  expect(fmt3(0)).toBe("0.000");
  expect(fmt3(null)).toBe("—");
  expect(fmt3(undefined)).toBe("—");
});
