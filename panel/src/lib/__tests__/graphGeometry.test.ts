import { describe, expect, test } from "vitest";
import {
  GRAPH_CENTER,
  arcDash,
  classDots,
  classRadius,
  fitViewBox,
  linkCurve,
  linkOpacity,
  linkWidth,
  outwardLabel,
  packageRadius,
  quadPoint,
  arcRing,
  satelliteRadius,
  satelliteSeparation,
  spreadAngles,
  unitTowards,
} from "../graphGeometry.js";

const dist = (a: { x: number; y: number }, b: { x: number; y: number }) => Math.hypot(a.x - b.x, a.y - b.y);

describe("unitTowards and quadPoint", () => {
  test("unit vector points at the target and has length 1", () => {
    const u = unitTowards({ x: 0, y: 0 }, { x: 3, y: 4 });
    expect(u.x).toBeCloseTo(0.6);
    expect(u.y).toBeCloseTo(0.8);
  });

  test("coincident points give a fixed direction instead of NaN", () => {
    expect(unitTowards({ x: 2, y: 2 }, { x: 2, y: 2 })).toEqual({ x: 1, y: 0 });
  });

  test("quadratic curve passes through its ends and its control-point midpoint", () => {
    const p = { x: 0, y: 0 };
    const q = { x: 10, y: 0 };
    const c = { x: 5, y: 10 };
    expect(quadPoint(p, c, q, 0)).toEqual(p);
    expect(quadPoint(p, c, q, 1)).toEqual(q);
    expect(quadPoint(p, c, q, 0.5)).toEqual({ x: 5, y: 5 });
  });
});

describe("linkCurve", () => {
  test("ends stop short of each node by its radius", () => {
    const p = { x: 100, y: 320 };
    const q = { x: 800, y: 320 };
    const c = linkCurve(p, q, { pull: 0, bend: 0, center: GRAPH_CENTER, fromRadius: 12, toRadius: 15 });
    expect(dist(c.start, p)).toBeCloseTo(12);
    expect(dist(c.end, q)).toBeCloseTo(15);
  });

  test("path string is a quadratic from start to end", () => {
    const c = linkCurve({ x: 0, y: 0 }, { x: 100, y: 0 }, { pull: 0, bend: 0, center: { x: 50, y: 50 }, fromRadius: 0, toRadius: 0 });
    expect(c.d.startsWith("M0.0 0.0 Q")).toBe(true);
    expect(c.d.split(" ")).toHaveLength(6);
  });

  test("bend offsets the midpoint sideways, so parallel links separate", () => {
    const o = { pull: 0, center: { x: 50, y: 50 }, fromRadius: 0, toRadius: 0 };
    const flat = linkCurve({ x: 0, y: 0 }, { x: 100, y: 0 }, { ...o, bend: 0 });
    const bent = linkCurve({ x: 0, y: 0 }, { x: 100, y: 0 }, { ...o, bend: 14 });
    expect(flat.mid.y).toBeCloseTo(0);
    expect(Math.abs(bent.mid.y)).toBeGreaterThan(5);
  });

  test("the point near the end lies between the midpoint and the end", () => {
    const c = linkCurve({ x: 0, y: 0 }, { x: 100, y: 0 }, { pull: 0, bend: 0, center: { x: 0, y: 0 }, fromRadius: 0, toRadius: 0 });
    expect(c.nearEnd.x).toBeGreaterThan(c.mid.x);
    expect(c.nearEnd.x).toBeLessThan(c.end.x);
  });
});

describe("ring layout", () => {
  test("first node sits at 12 o'clock and every node is on the ring", () => {
    const { points, radius } = arcRing([10, 10, 10, 10], 0, { x: 0, y: 0 }, 5);
    expect(points[0]!.x).toBeCloseTo(0);
    expect(points[0]!.y).toBeLessThan(0);
    for (const p of points) expect(dist(p, { x: 0, y: 0 })).toBeCloseTo(radius);
  });

  test("one node sits at the centre and none gives no points", () => {
    expect(arcRing([10], 0, { x: 5, y: 6 }, 100).points).toEqual([{ x: 5, y: 6 }]);
    expect(arcRing([], 0, { x: 5, y: 6 }, 100).points).toEqual([]);
  });

  test("the ring grows with the nodes so neighbours never overlap", () => {
    const radii = [60, 8, 40, 8, 30, 8, 50, 8, 20, 8, 45, 8];
    const { points } = arcRing(radii, 10, { x: 0, y: 0 }, 50);
    for (let i = 0; i < points.length; i++) {
      const j = (i + 1) % points.length;
      expect(dist(points[i]!, points[j]!)).toBeGreaterThanOrEqual(radii[i]! + radii[j]! - 0.5);
    }
    expect(arcRing(radii, 10, { x: 0, y: 0 }, 50).radius).toBeGreaterThan(arcRing([8, 8, 8], 10, { x: 0, y: 0 }, 50).radius);
  });

  test("satellites keep a minimum angular gap, capped at half a radian", () => {
    const placed = spreadAngles(
      [
        { id: "a", angle: 0 },
        { id: "b", angle: 0.05 },
        { id: "c", angle: 0.1 },
      ],
      0.4,
    );
    expect(placed.map((p) => p.id)).toEqual(["a", "b", "c"]);
    expect(placed[1]!.angle - placed[0]!.angle).toBeCloseTo(0.4);
    expect(placed[2]!.angle - placed[1]!.angle).toBeCloseTo(0.4);
    expect(satelliteSeparation(1)).toBe(0.5);
    expect(satelliteSeparation(20)).toBeCloseTo((2 * Math.PI) / 20);
  });

  test("spreadAngles sorts by angle before spreading", () => {
    expect(spreadAngles([{ id: "z", angle: 2 }, { id: "a", angle: -1 }], 0.1).map((p) => p.id)).toEqual(["a", "z"]);
  });
});

describe("label placement", () => {
  const center = { x: 0, y: 0 };

  test("a node to the right gets a start-anchored label outside it", () => {
    const s = outwardLabel(center, { x: 100, y: 0 }, 20);
    expect(s.anchor).toBe("start");
    expect(s.x).toBeCloseTo(120);
    expect(s.y).toBeCloseTo(0);
    expect(s.baseline).toBe("middle");
  });

  test("a node to the left gets an end-anchored label", () => {
    expect(outwardLabel(center, { x: -100, y: 0 }, 20).anchor).toBe("end");
  });

  test("a node at the top gets a middle label above it that stacks its second line upward", () => {
    const s = outwardLabel(center, { x: 0, y: -100 }, 20);
    expect(s.anchor).toBe("middle");
    expect(s.baseline).toBe("auto");
    expect(s.y).toBeCloseTo(-120);
    expect(s.step).toBeLessThan(0);
  });

  test("a node at the bottom gets a label that grows downward", () => {
    const s = outwardLabel(center, { x: 0, y: 100 }, 20);
    expect(s.baseline).toBe("hanging");
    expect(s.y).toBeCloseTo(120);
    expect(s.step).toBeGreaterThan(0);
  });

  test("the label never lands on the centre side of its node", () => {
    for (let deg = 0; deg < 360; deg += 15) {
      const a = (deg * Math.PI) / 180;
      const node = { x: 200 * Math.cos(a), y: 200 * Math.sin(a) };
      const s = outwardLabel(center, node, 20);
      expect(dist(s, center)).toBeGreaterThan(dist(node, center));
    }
  });
});

describe("node sizes and dots", () => {
  test("package radius grows with class count, class radius with degree up to a cap", () => {
    expect(packageRadius(16)).toBeGreaterThan(packageRadius(1));
    expect(packageRadius(0)).toBe(12);
    expect(classRadius(0)).toBe(9);
    expect(classRadius(100)).toBe(16);
    expect(satelliteRadius(true)).toBeLessThan(satelliteRadius(false));
  });

  test("class dots stay inside the package circle", () => {
    const r = 30;
    for (const p of classDots(25, r, { x: 0, y: 0 })) expect(dist(p, { x: 0, y: 0 })).toBeLessThanOrEqual(r - 6 + 1e-9);
    expect(classDots(0, r, { x: 0, y: 0 })).toEqual([]);
  });
});

describe("weights and arcs", () => {
  test("link width and opacity grow with strength and clamp to 0..1", () => {
    expect(linkWidth(1)).toBeGreaterThan(linkWidth(0));
    expect(linkWidth(5)).toBe(linkWidth(1));
    expect(linkOpacity(0)).toBeCloseTo(0.32);
    expect(linkOpacity(1)).toBeCloseTo(0.92);
  });

  test("the inside-share arc is a dash over the full circumference", () => {
    const [on, total] = arcDash(10, 0.5).split(" ").map(Number);
    expect(total).toBeCloseTo(2 * Math.PI * 10, 1);
    expect(on).toBeCloseTo(total! / 2, 1);
    expect(arcDash(10, 2).split(" ")[0]).toBe(arcDash(10, 1).split(" ")[0]);
  });

  test("viewBox fits the box with padding and never has zero size", () => {
    expect(fitViewBox({ x: 10, y: 20, width: 100, height: 50 }, 5)).toBe("5.0 15.0 110.0 60.0");
    expect(fitViewBox({ x: 0, y: 0, width: 0, height: 0 }, 0)).toBe("0.0 0.0 1.0 1.0");
  });
});
