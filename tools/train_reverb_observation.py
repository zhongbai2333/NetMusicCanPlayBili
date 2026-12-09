#!/usr/bin/env python3
"""比较独立混响增益与 96 条射线的不同分配，沿用冻结的高采样标签。"""

import argparse
from collections import Counter
import csv
import json
from pathlib import Path

import numpy as np

from evaluate_reverb_connectivity import estimate, sealed, snapshot, wet_power
from evaluate_reverb_generalization import augment, export_weights, model_fit, read_model, verify_splits
from render_reverb_listening import RATE, LATE_RAMP, LATE_START, fade_in, noise_bands, synthesize_ir
from train_reverb_envelope import (
    ENERGY_CONTROLS, FLOOR, GEOMETRY_FEATURES, TIMES, controls, for_model, mlp_fit,
    normalize_input, predict, read_examples, reconstruct,
)
from train_reverb_gap import fine_tune, references, render_listening, route_splits

PROBES = ("uniform", "stratified", "reciprocal", "depth-balanced")
AVAILABLE_PROBES = (*PROBES, "reserve-reverse", "reserve-reverse-64", "reserve-depth", "reserve-topology")
DATASETS = ("checked-original", "checked-generalization", "checked-routes", "dataset")
SHAPE_POWER = .001
LIMIT = 15 * 1024


def choose_profile(row, model, audits):
    if sealed(row, audits) or row["dry_geometry"]:
        return np.zeros_like(row["target"])
    if model[-1].size == 40:
        return estimate(row, model)
    output = predict(for_model(row, model), model)
    profile = reconstruct(output[:40])
    observed_power = wet_power(profile)
    gain = np.expm1(np.clip(output[40], 0, 24)) * FLOOR
    return profile * (gain / max(observed_power, 1e-24))


def fit_separated(rows, gain_weight, width=32):
    """同一个隐层分别预测归一化包络和总能量。仅对目标有尾音的记录学习形状。"""
    examples = []
    for row in rows:
        power = wet_power(row["target"])
        input_values = np.concatenate((row["x"], row["connection"]))
        profile = row["target"] * (SHAPE_POWER / max(power, FLOOR))
        target = np.r_[controls(profile), np.log1p(power / FLOOR)]
        examples.append(dict(row, x=input_values, y=target, wet=power >= 1e-8))
    mu, inverse = normalize_input(examples)
    features = (np.vstack([row["x"] for row in examples]) - mu) * inverse
    targets = np.vstack([row["y"] for row in examples])
    wet = np.array([row["wet"] for row in examples])
    center = np.r_[targets[wet, :-1].mean(axis=0), targets[:, -1].mean()]
    spread = np.r_[targets[wet, :-1].std(axis=0), targets[:, -1].std()]
    scale = np.maximum(spread, np.r_[np.full(ENERGY_CONTROLS, .7), np.full(10, .10), .7])
    weight = np.ones_like(targets)
    weight[~wet, :-1] = 0
    weight[:, -1] = gain_weight
    first, bias, second, output_bias = mlp_fit(features, (targets - center) / scale, width, .025, 841, weight)
    return tuple(np.asarray(layer, dtype="<f4") for layer in (mu, inverse, first, bias, second * scale,
                                                            output_bias * scale + center))


def fit_gain_head(rows, model, correction):
    """保留原有 40 项包络权重，只在共享隐层上拟合一个保守的增益校准。"""
    mu, scale, first, bias, second, output_bias = model
    x = np.asarray([for_model(row, model) for row in rows])
    h = np.maximum(0, (x - mu) * scale @ first + bias)
    base = h @ second + output_bias
    base_gain = np.log1p(np.array([wet_power(reconstruct(values)) for values in base]) / FLOOR)
    target = np.log1p(np.array([wet_power(row["target"]) for row in rows]) / FLOOR)
    desired = base_gain + correction * np.clip(target - base_gain, -3, 3)
    activation = np.column_stack((h, np.ones(len(h))))
    penalty = np.r_[np.full(h.shape[1], .003 * len(h)), 0]
    gain = np.linalg.solve(activation.T @ activation + np.diag(penalty), activation.T @ desired)
    return (mu, scale, first, bias,
            np.column_stack((second, gain[:-1])).astype("<f4"),
            np.r_[output_bias, gain[-1]].astype("<f4"))


def load_observations(dataset, observed, listening_raw, probes=PROBES):
    baseline = {}
    alternatives = {name: {} for name in probes}
    locations = {}
    for group in DATASETS:
        previous = dataset / group
        fresh = observed / group
        with (previous / "manifest.csv").open(encoding="utf-8") as before, (
            fresh / "manifest.csv"
        ).open(encoding="utf-8") as after:
            if list(csv.DictReader(before)) != list(csv.DictReader(after)):
                raise ValueError(f"地图或分组发生变化 {group}")
        rows = read_examples(previous, listening_raw)
        baseline[group] = rows
        for row in rows:
            label = row["id"]
            if label in locations:
                raise ValueError(f"样本名称重复 {label}")
            locations[label] = fresh
            geometry = row["x"][:GEOMETRY_FEATURES]
            for name in probes:
                record = np.fromfile(fresh / name / f"{label}-input.f32", dtype="<f4")
                sparse = record[32:].reshape(-1, 2, 3)
                connection = record[28:32]
                if (not np.array_equal(geometry, record[:28])
                        or (name != "reserve-topology" and not np.array_equal(row["connection"], connection))
                        or not np.isfinite(connection).all()
                        or sparse.shape != row["sparse"].shape or not np.isfinite(sparse).all()):
                    raise ValueError(f"观测格式变化 {label} {name}")
                if name == "uniform" and not np.array_equal(sparse, row["sparse"]):
                    raise ValueError(f"基线探测与冻结输入不一致 {label}")
                alternatives[name][label] = dict(
                    row, x=np.r_[geometry, controls(sparse)], sparse=sparse, connection=connection,
                    dry_geometry=bool(sparse.sum() < 1e-11 and geometry[5::4].mean() < .55),
                )
    return baseline, alternatives, locations


def replace_inputs(rows, observations):
    updated = []
    for row in rows:
        measured = observations[row["id"]]
        updated.append(dict(row, x=measured["x"], sparse=measured["sparse"], connection=measured["connection"],
                            dry_geometry=measured["dry_geometry"]))
    return updated


def probe_counts(rows, observations):
    wet = [row for row in rows if wet_power(row["target"]) >= 1e-8]
    dry = [row for row in rows if wet_power(row["target"]) < 1e-8]
    return {
        name: {
            "reference_wet": len(wet), "reference_dry": len(dry),
            "missed_wet": sum(wet_power(by_id[row["id"]]["sparse"]) < 1e-8 for row in wet),
            "returns_in_reference_dry": sum(wet_power(by_id[row["id"]]["sparse"]) >= 1e-8 for row in dry),
        }
        for name, by_id in observations.items()
    }


def costs(rows, locations, probes=PROBES):
    values = {name: [] for name in probes}
    for row in rows:
        source = locations[row["id"]] / (row["id"] + "-cost.csv")
        with source.open(encoding="utf-8") as file:
            for item in csv.DictReader(file):
                if item["probe"] in values:
                    values[item["probe"]].append((int(item["reads"]), int(item["nanos"]) / 1e6))
    return {name: {"p50_reads": float(np.percentile(array[:, 0], 50)),
                   "p95_reads": float(np.percentile(array[:, 0], 95)),
                   "p50_ms": float(np.percentile(array[:, 1], 50)),
                   "p95_ms": float(np.percentile(array[:, 1], 95))}
            for name, values in values.items() if (array := np.asarray(values)).size}


def validation_score(group, model, audits):
    check = snapshot(group, {"candidate": lambda row: choose_profile(row, model, audits)})["summary"]["candidate"]
    return (check["gain_mae_db"] + .40 * check["edc_rmse_db"] + .12 * check["100_200ms_share_mae_pp"]
            + 18 * (check["false_dry"] + check["false_wet"]) / len(group))


def export_audio_case(destination, model, rows, listening_raw):
    """给现有 Java 验证器导出同一组控制点、分频噪声、尾音与参照。"""
    destination.mkdir(parents=True, exist_ok=True)
    export_weights(destination, model, rows)
    row = next(row for row in rows if row["condition"] == "open")
    encoded = predict(for_model(row, model), model).astype("<f4")
    native = np.fromfile(listening_raw / "open-efx.f32", dtype="<f4").reshape(-1, 2)
    noise = noise_bands(len(native)).astype("<f4")
    gate = fade_in(np.arange(len(native)) / RATE, LATE_START, LATE_RAMP)[:, None]
    native_energy = float(np.sum((native * gate)**2))
    energy = float(np.expm1(np.clip(float(encoded[40]), 0, 24)) * FLOOR * (RATE / 100)) if len(encoded) == 41 else native_energy
    if energy <= 0:
        raise ValueError("固定开放场景的模型增益无效")

    def save(profile, power, path):
        raw = synthesize_ir(TIMES, profile, noise) * gate
        raw *= np.sqrt(power / np.sum(raw**2))
        raw.astype("<f4").tofile(path)

    save(reconstruct(encoded[:40]), energy, destination / "open-learned.f32")
    save(reconstruct(row["y"]), native_energy, destination / "open-oracle_controls.f32")
    noise.tofile(destination / "noise.f32")
    np.r_[encoded, native_energy].astype("<f4").tofile(destination / "ir-input.f32")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dataset", type=Path)
    parser.add_argument("observations", type=Path)
    parser.add_argument("listening_raw", type=Path)
    parser.add_argument("previous_model", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--probes", choices=AVAILABLE_PROBES, nargs="+", default=PROBES)
    parser.add_argument("--previous-probe", choices=AVAILABLE_PROBES, default="uniform")
    parser.add_argument("--width", choices=(32, 48), type=int, default=32)
    args = parser.parse_args()
    probes = tuple(dict.fromkeys((*args.probes, args.previous_probe)))
    corpus, observations, locations = load_observations(args.dataset, args.observations, args.listening_raw, probes)
    original, broad, old_routes, new_routes = (corpus[name] for name in DATASETS)
    verify_splits(original + broad + old_routes + new_routes)
    routes, duplicates = route_splits(old_routes, new_routes)
    audits = {}
    for folder in ("checked-routes", "dataset"):
        with (args.dataset / folder / "routes.csv").open(encoding="utf-8") as file:
            audits.update((row["id"], row) for row in csv.DictReader(file))

    train = [row for row in original + broad + routes if row["split"] in ("train", "route-train", "gap-train")]
    validation_sets = {
        "structures_and_layouts": [row for row in broad if row["split"] == "validation" and not row["kind"].startswith("world-")],
        "terrain": [row for row in broad if row["split"] == "validation" and row["kind"].startswith("world-")],
        "old_routes": [row for row in routes if row["split"] == "route-validation"],
        "new_routes": [row for row in routes if row["split"] == "gap-validation"],
    }
    previous = read_model(args.previous_model)
    candidates = {"previous": (args.previous_probe, previous)}
    for name, measured in observations.items():
        augmented = augment(replace_inputs(train, measured))
        absolute = model_fit(augmented, args.width, .025, 841, True)
        coupled = fine_tune(augmented, absolute, .10, 2, 64)
        candidates[name + "-coupled"] = (name, coupled)
        for importance in (1, 3):
            candidates[f"{name}-separate-gain-{importance}"] = (name, fit_separated(augmented, importance, args.width))
        for correction in (.35, .70):
            candidates[f"{name}-gain-head-{correction:.2f}"] = (name, fit_gain_head(augmented, coupled, correction))

    validation = {name: {group: validation_score(replace_inputs(rows, observations[probe]), model, audits)
                         for group, rows in validation_sets.items()}
                  for name, (probe, model) in candidates.items()}
    rank = lambda name: np.mean(list(validation[name].values()))
    winner = min((name for name in candidates if name != "previous"), key=rank)
    best = {name: min((candidate for candidate in candidates if candidate.startswith(name + "-")), key=rank)
            for name in probes}
    best_separated = min((name for name, (_, model) in candidates.items() if model[-1].size == 41), key=rank)
    best_normalized = min((name for name in candidates if "-separate-" in name), key=rank)
    compared = list(dict.fromkeys(
        ["previous", *[probe + "-coupled" for probe in probes], *best.values(),
         min((n for n in candidates if n.startswith(args.previous_probe + "-separate")), key=rank),
         best_normalized, best_separated, winner]
    ))
    open_routes, batches = references([row for row in routes if row["split"] == "route-test"], args.dataset / "dataset")
    tests = {
        "independent_old_routes": open_routes,
        "new_routes": [row for row in routes if row["split"] == "gap-test"],
        "structures": [row for row in broad if row["split"] == "oodeval" and row["kind"].startswith("vanilla-")],
        "unseen_layouts": [row for row in broad if row["split"] == "oodeval" and not row["kind"].startswith("vanilla-")],
        "original": [row for row in original if row["split"] == "test"],
        "movement": [row for row in broad if row["split"] == "dynamic"],
        "terrain": [row for row in broad if row["split"] in ("worldtest", "worldfresh")],
    }

    def method(name):
        probe, model = candidates[name]
        measured = observations[probe]
        return lambda row: choose_profile(replace_inputs([row], measured)[0], model, audits)

    methods = {name: method(name) for name in compared}
    heldout = {group: snapshot(rows, methods) | {"probe_counts": probe_counts(rows, observations),
                                               "cost": costs(rows, locations, probes)}
               for group, rows in tests.items()}
    args.output.mkdir(parents=True, exist_ok=True)
    listening = [row for row in original if row["split"] == "listening"]
    probe, model = candidates[winner]
    export_audio_case(args.output, model, replace_inputs(listening, observations[probe]), args.listening_raw)
    if winner != best_separated:
        probe, model = candidates[best_separated]
        export_audio_case(args.output / "separated", model, replace_inputs(listening, observations[probe]), args.listening_raw)
    size_limit = LIMIT if args.width == 32 else 23 * 1024
    assert (args.output / "model.bin").stat().st_size <= size_limit
    sample = next(row for row in open_routes if row["id"] == "acoustic-route-53-open")
    gap = render_listening(args.output, sample,
                           {"上一轮 MLP": methods["previous"], "本轮 MLP": methods[winner],
                            "独立高采样参考": lambda row: row["target"]}, batches[sample["id"]])
    report = {"selected": winner, "best_separated": best_separated, "best_normalized": best_normalized, "best_by_probe": best,
              "train_cases": len(train), "width": args.width, "previous_probe": args.previous_probe,
              "duplicates": duplicates, "validation": validation,
              "held_out": heldout, "gap_listening": gap}
    (args.output / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({**report, "held_out": {key: {k: item[k] for k in ("summary", "probe_counts", "cost")}
                                            for key, item in heldout.items()}}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
