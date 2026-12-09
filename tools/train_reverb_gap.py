#!/usr/bin/env python3
"""为小 MLP 加入晚期总能量和衰减时间分布的损失，按留出地图核对。"""

import argparse
import csv
import json
from pathlib import Path

import numpy as np
from scipy.ndimage import gaussian_filter1d

from evaluate_reverb_connectivity import estimate, profile_from_file, sealed, snapshot, wet_power
from evaluate_reverb_generalization import augment, export_model, legacy_map, model_fit, read_model, verify_splits
from render_reverb_listening import (
    RATE, LATE_RAMP, LATE_START, add_impulse_source, convolve, fade_in, noise_bands, synthesize_ir, write_pcm24,
)
from train_reverb_envelope import (
    CENTERS, ENERGY_CONTROLS, FLOOR, GATE, GEOMETRY_FEATURES, TIMES, controls, for_model, read_examples, reconstruct,
)

CUTS = np.array([.10, .15, .20, .25, .30, .40, .55, .75])
CUMULATIVE = (TIMES[:, None] < CUTS).astype(float)
INTERPOLATION = np.column_stack([np.interp(TIMES, CENTERS, column) for column in np.eye(len(CENTERS))])
GATED_POWER = GATE**2


def profile_targets(rows):
    bins = np.asarray([row["target"].sum(axis=(1, 2)) for row in rows]) * GATED_POWER / FLOOR
    total = bins.sum(axis=1)
    return np.log1p(total), (bins @ CUMULATIVE) / (1 + total[:, None]), total >= 10


def acoustic_gradient(output, target_loudness, target_time, wet, strength_weight, time_weight):
    """对合成器使用的插值、分频能量和门控求导。"""
    raw = output[:, :ENERGY_CONTROLS].reshape(-1, len(CENTERS), 3)
    exp_levels = np.exp(INTERPOLATION @ np.clip(raw, 0, 16))
    bins = (exp_levels - 1).sum(axis=2) * GATED_POWER
    total = 1 + bins.sum(axis=1, keepdims=True)
    shape = (bins @ CUMULATIVE) / total
    # 对数能量用 Huber 梯度，减少极弱真值或孤立命中的支配。
    loudness = strength_weight * np.clip(np.log(total[:, 0]) - target_loudness, -2, 2) * wet
    shape_delta = time_weight * (shape - target_time) * wet[:, None] / len(CUTS)
    bin_gradient = (loudness[:, None] + shape_delta @ CUMULATIVE.T
                    - (shape_delta * shape).sum(axis=1, keepdims=True)) / total
    band_gradient = exp_levels * (bin_gradient * GATED_POWER)[:, :, None]
    level_gradient = (INTERPOLATION.T @ band_gradient) * ((raw > 0) & (raw < 16))
    return level_gradient.reshape(-1, ENERGY_CONTROLS)


def fine_tune(train, initial, strength, shape, epochs, *, freeze_hidden=False):
    mean, inverse, first, bias, second, output_bias = [layer.astype(float) for layer in initial]
    x = (np.vstack([for_model(row, initial) for row in train]) - mean) * inverse
    target = np.vstack([row["y"] for row in train])
    center = target.mean(axis=0)
    scale = np.maximum(target.std(axis=0), np.r_[np.full(ENERGY_CONTROLS, .7),
                                             np.full(target.shape[1] - ENERGY_CONTROLS, .10)])
    units = (target - center) / scale
    second /= scale
    output_bias = (output_bias - center) / scale
    log_power, time, wet = profile_targets(train)
    weights = [first, bias, second, output_bias]
    momentum = [np.zeros_like(weight) for weight in weights]
    variance = [np.zeros_like(weight) for weight in weights]
    rng = np.random.default_rng(610439)
    step = 0
    for _ in range(epochs):
        for batch in np.array_split(rng.permutation(len(x)), 8):
            sample = x[batch]
            activation = np.maximum(0, sample @ first + bias)
            prediction = activation @ second + output_bias
            physical = acoustic_gradient(prediction * scale + center, log_power[batch], time[batch],
                                         wet[batch], strength, shape)
            derivative = (prediction - units[batch]) / units.shape[1]
            derivative[:, :ENERGY_CONTROLS] += physical * scale[:ENERGY_CONTROLS]
            derivative /= len(batch)
            hidden = (derivative @ second.T) * (activation > 0)
            gradients = [sample.T @ hidden, hidden.sum(axis=0), activation.T @ derivative, derivative.sum(axis=0)]
            step += 1
            update_from = 2 if freeze_hidden else 0
            for weight, gradient, velocity, speed in zip(
                    weights[update_from:], gradients[update_from:], momentum[update_from:], variance[update_from:], strict=True):
                velocity *= .9
                velocity += .1 * gradient
                speed *= .999
                speed += .001 * gradient**2
                weight -= .001 * (velocity / (1 - .9**step)) / (np.sqrt(speed / (1 - .999**step)) + 1e-8)
    return tuple(np.asarray(layer, dtype="<f4") for layer in
                 (mean, inverse, first, bias, second * scale, output_bias * scale + center))


def route_splits(old, new):
    """用开放状态的几何与稀疏探测指纹排除跨分组重复。"""
    unique = set()
    retained = set()
    rows = old + new
    # 新留出组也排除上一轮权重已见过的地图。
    priority = ("route-test", "route-validation", "route-train", "gap-test", "gap-validation", "gap-train")
    for split in priority:
        for row in rows:
            if row["split"] != split or row["condition"] != "open":
                continue
            signature = (row["x"][:GEOMETRY_FEATURES].tobytes(), row["sparse"].tobytes())
            if signature in unique:
                continue
            unique.add(signature)
            retained.add(row["map"])
    return [row for row in rows if row["map"] in retained], sorted({row["map"] for row in rows} - retained)


def references(rows, folder):
    original = {}
    repeated = []
    for row in rows:
        if row["condition"] == "sealed":
            repeated.append(row)
            continue
        original[row["id"]] = [row["target"]] + [
            gaussian_filter1d(profile_from_file(path), .85, axis=0, mode="constant")
            for path in sorted(folder.glob(row["map"] + "-resample-*.f32"))
        ]
        if len(original[row["id"]]) < 3:
            raise ValueError(f"缺少独立参考批次 {row['id']}")
        target = np.mean(original[row["id"]][1:], axis=0)
        repeated.append(dict(row, target=target, y=controls(target)))
    return repeated, original


def cumulative(profile):
    bins = profile.sum(axis=(1, 2)) * GATED_POWER
    return bins @ CUMULATIVE / max(bins.sum(), 1e-12)


def scores(rows, plans):
    report = snapshot(rows, plans)
    wet = [row for row in rows if wet_power(row["target"]) >= 1e-8]
    for name, choose in plans.items():
        if wet:
            report["summary"][name]["arrival_cdf_mae_pp"] = float(np.mean([
                np.mean(np.abs(cumulative(row["target"]) - cumulative(choose(row)))) * 100 for row in wet
            ]))
    return report


def validation_score(groups, model, audits):
    values = {}
    for name, rows in groups.items():
        plan = lambda row: np.zeros_like(row["target"]) if sealed(row, audits) else estimate(row, model)
        summary = scores(rows, {"candidate": plan})["summary"]["candidate"]
        values[name] = (
            summary["gain_mae_db"] + .45 * summary["arrival_cdf_mae_pp"] + .40 * summary["edc_rmse_db"]
            + 18 * (summary["false_dry"] + summary["false_wet"]) / len(rows)
        )
    return values


def render_listening(output, sample, plan, batches):
    source = add_impulse_source()
    noise = noise_bands(len(TIMES) * RATE // 100)
    gate = fade_in(np.arange(len(noise)) / RATE, LATE_START, LATE_RAMP)[:, None]
    dry = np.repeat(source[:, None], 2, axis=1) / np.sqrt(2)
    windows = (.49, .60, .70, .80, .90, 1.00, 1.14)
    parts = [slice(round(a * RATE), round(b * RATE)) for a, b in zip(windows[:-1], windows[1:], strict=True)]

    def tail(profile):
        return convolve(source, synthesize_ir(TIMES, profile, noise) * gate)

    def gap(label, wet):
        local = np.array([np.sum(wet[part]**2) for part in parts])
        return {"id": label, "power": float(np.sum(wet**2)),
                "first_gap_shares_pct": (100 * local / max(local.sum(), 1e-24)).tolist()}

    def late_peak(profile):
        power = profile.sum(axis=(1, 2)) * GATED_POWER
        before, pulse, after = [
            power[(TIMES >= start) & (TIMES < end)].sum()
            for start, end in ((1.45, 1.51), (1.51, 1.57), (1.57, 1.63))
        ]
        return {
            "1500ms_power": float(pulse),
            "1500ms_share_pct": float(100 * pulse / max(power.sum(), 1e-24)),
            "1500ms_prominence_db": float(10 * np.log10(max(pulse, 1e-12) / max(before, after, 1e-12))),
        }

    profiles = {name: profile(sample) for name, profile in plan.items()}
    choices = {name: tail(profile) for name, profile in profiles.items()}
    target_rms = np.linalg.norm(dry) * 10**(-12 / 20)
    mixed = {name: dry + tap * target_rms / np.linalg.norm(tap) for name, tap in choices.items()}
    global_gain = .80 / max(np.abs(wav).max() for wav in mixed.values())
    names = list(mixed)
    np.random.default_rng(329140).shuffle(names)
    for label, name in zip("ABC", names, strict=True):
        write_pcm24(output / f"gap-{label}.wav", global_gain * mixed[name])
    (output / "gap-key.txt").write_text(
        "\n".join(f"{label}  {name}" for label, name in zip("ABC", names, strict=True)) + "\n", encoding="utf-8")
    return {"windows_seconds": windows, "equal_wet_to_dry_db": -12,
            "late_peak_window_seconds": [1.51, 1.57],
            "profiles": [gap(name, wet) | late_peak(profiles[name]) for name, wet in choices.items()],
            "reference_batches": [gap(f"batch_{index}", tail(profile)) | late_peak(profile) | {"impulse_power": wet_power(profile)}
                                  for index, profile in enumerate(batches)]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("connectivity_root", type=Path)
    parser.add_argument("dataset", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--previous-model", type=Path, help="用作对照和继续训练起点的上一版权重")
    parser.add_argument("--listening-raw", type=Path, help="Java 卷积核对所用的固定 OpenAL 试听夹具")
    args = parser.parse_args()
    root = args.connectivity_root
    raw = args.listening_raw or root / "checked-listening"
    original, broad, old_routes, new_routes = (
        read_examples(path, raw) for path in (root / "checked-original", root / "checked-generalization",
                                              root / "checked-routes", args.dataset))
    verify_splits(original + broad + old_routes + new_routes)
    audits = {}
    for folder in (root / "checked-routes", args.dataset):
        with (folder / "routes.csv").open(encoding="utf-8") as source:
            audits.update((row["id"], row) for row in csv.DictReader(source))
    routes, duplicates = route_splits(old_routes, new_routes)
    train = [row for row in original + broad + routes if row["split"] in ("train", "route-train", "gap-train")]
    groups = {
        "broad": [row for row in broad if row["split"] == "validation"],
        "old_routes": [row for row in routes if row["split"] == "route-validation"],
        "new_routes": [row for row in routes if row["split"] == "gap-validation"],
    }
    previous_model = args.previous_model or root / "checked-final" / "model.bin"
    original_model = read_model(previous_model)
    augmented = augment(train)
    candidates = {"previous": original_model}
    for width, penalty in ((24, .018), (32, .025)):
        baseline = model_fit(augmented, width, penalty, 841, True)
        candidates[f"controls-{width}"] = baseline
        for tag, strength, shape, epochs in (
            ("balanced", .10, 2, 64), ("timing", .06, 5, 64),
            ("light", .015, .35, 20), ("light-timing", .01, .9, 20),
        ):
            candidates[f"{tag}-{width}"] = fine_tune(augmented, baseline, strength, shape, epochs)
    if args.previous_model:
        for name, strength, shape, epochs in (("warm-light", .015, .35, 20), ("warm-timing", .06, 5, 32)):
            candidates[name] = fine_tune(augmented, original_model, strength, shape, epochs)
    validation = {name: validation_score(groups, model, audits) for name, model in candidates.items()}
    fitted = [name for name in candidates if name != "previous"]
    winner = min(fitted, key=lambda name: np.mean(list(validation[name].values())))
    model = candidates[winner]
    fresh_reference, batches = references([row for row in routes if row["split"] == "route-test"], args.dataset)
    test = {
        "independent_old_routes": fresh_reference,
        "new_routes": [row for row in routes if row["split"] == "gap-test"],
        "structures": [row for row in broad if row["split"] == "oodeval" and row["kind"].startswith("vanilla-")],
        "unseen_layouts": [row for row in broad if row["split"] == "oodeval" and not row["kind"].startswith("vanilla-")],
        "original": [row for row in original if row["split"] == "test"],
        "movement": [row for row in broad if row["split"] == "dynamic"],
        "terrain": [row for row in broad if row["split"] in ("worldtest", "worldfresh")],
    }
    named = {"上一轮 MLP": original_model, "本轮候选 MLP": model}
    compared = {label: lambda row, weights=weights: (
        np.zeros_like(row["target"]) if sealed(row, audits) else estimate(row, weights)
    ) for label, weights in named.items()}
    heldout = {name: scores(rows, compared | {"参考控制点": lambda row: reconstruct(row["y"])})
               for name, rows in test.items()}
    args.output.mkdir(parents=True, exist_ok=True)
    sample = next(row for row in fresh_reference if row["id"] == "acoustic-route-53-open")
    gap = render_listening(args.output, sample, compared | {"独立高采样参考": lambda row: row["target"]},
                           batches[sample["id"]])
    export_model(args.output, model, [row for row in original if row["split"] == "listening"], raw)
    report = {"selected": winner, "train_cases": len(train),
              "train_maps": len({row.get("map", legacy_map(row)) for row in train}),
              "duplicates": duplicates, "validation": validation,
              "source_rows": {"original": len(original), "broad": len(broad),
                              "old_routes": len(old_routes), "new_routes": len(new_routes)},
              "previous_model": str(previous_model), "held_out": heldout, "gap_listening": gap}
    (args.output / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({**report, "held_out": {name: info["summary"] for name, info in heldout.items()}},
                     ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
