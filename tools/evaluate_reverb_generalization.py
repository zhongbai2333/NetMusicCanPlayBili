#!/usr/bin/env python3
"""按地图训练混响包络 MLP，并在保留的原版结构、地形和移动序列上和旧版权重对照。"""

import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
import struct

import numpy as np

from train_reverb_envelope import (
    ENERGY_CONTROLS,
    GEOMETRY_FEATURES,
    GATE,
    TIMES,
    audio_pack,
    candidate_profiles,
    controls,
    for_model,
    metrics,
    mlp_fit,
    normalize_input,
    predict,
    read_examples,
    reconstruct,
)


def reflect(row, across_x, across_z):
    """在世界坐标镜像几何摘要和标签，不跨数据分组。"""
    values = row["x"].copy()
    geometry = values[4:GEOMETRY_FEATURES].reshape(6, 4)
    if across_x:
        values[0] *= -1
        geometry[[0, 1]] = geometry[[1, 0]]
        values[GEOMETRY_FEATURES + ENERGY_CONTROLS:] *= -1
    if across_z:
        values[2] *= -1
        geometry[[4, 5]] = geometry[[5, 4]]
    target = row["target"][:, ::-1, :].copy() if across_x else row["target"]
    sparse = row["sparse"][:, ::-1, :].copy() if across_x else row["sparse"]
    return dict(row, x=values, target=target, sparse=sparse, y=controls(target))


def augment(rows):
    return [reflect(row, x, z) for row in rows for x, z in ((False, False), (True, False),
                                                          (False, True), (True, True))]


def read_model(path):
    data = path.read_bytes()
    inputs, width, outputs = struct.unpack_from("<3i", data)
    sizes = [(inputs,), (inputs,), (inputs, width), (width,), (width, outputs), (outputs,)]
    values = np.frombuffer(data, dtype="<f4", offset=12)
    ends = np.cumsum([0] + [int(np.prod(shape)) for shape in sizes])
    if values.size != ends[-1]:
        raise ValueError("旧模型文件长度无效")
    return tuple(values[a:b].reshape(shape) for a, b, shape in zip(ends[:-1], ends[1:], sizes, strict=True))


def legacy_map(row):
    identifier = row["id"]
    return identifier.removesuffix("-open").removesuffix("-sealed") if identifier.startswith("map-") else identifier


def verify_splits(data):
    maps = {}
    for row in data:
        key = row.get("map", legacy_map(row))
        split = row["split"]
        if maps.setdefault(key, split) != split:
            raise ValueError(f"地图跨训练与评估分组 {key}")


def model_fit(rows, width, penalty, seed, use_connection):
    if use_connection:
        if any(len(row["connection"]) != 4 for row in rows):
            raise ValueError("训练连通特征前须重新导出旧场景")
        rows = [dict(row, x=np.concatenate((row["x"], row["connection"]))) for row in rows]
    baseline, scale = normalize_input(rows)
    x = (np.vstack([row["x"] for row in rows]) - baseline) * scale
    y = np.vstack([row["y"] for row in rows])
    y_mean = y.mean(axis=0)
    y_scale = np.maximum(y.std(axis=0), np.r_[np.full(ENERGY_CONTROLS, .7),
                                             np.full(len(y_mean) - ENERGY_CONTROLS, .10)])
    first, bias, second, output_bias = mlp_fit(x, (y - y_mean) / y_scale, width, penalty, seed)
    return tuple(np.asarray(layer, dtype="<f4") for layer in (
        baseline, scale, first, bias, second * y_scale, output_bias * y_scale + y_mean,
    ))


def select_training(rows, validation):
    full = augment(rows)
    selective = augment([row for row in rows if row["kind"] != "portal-walk"])
    selective += [reflect(row, x, z) for row in rows if row["kind"] == "portal-walk"
                  for x, z in ((False, False), (True, True))]
    pooled = {label: augment(group) for label, group in validation.items()}
    candidates = []
    connection_available = all(len(row["connection"]) == 4 for row in rows)
    settings = [("all", full, False), ("balanced_movement", selective, False)]
    if connection_available:
        settings.extend((("all", full, True), ("balanced_movement", selective, True)))
    for sampling, sample, use_connection in settings:
        for width, penalty in ((16, .03), (24, .018), (32, .025)):
            model = model_fit(sample, width, penalty, 841, use_connection)
            errors = {}
            for name, group in pooled.items():
                score = metrics(group, model)["aggregate"]["learned"]
                errors[name] = (score.get("edc_rmse_db", 0) + .45 * score.get("gain_mae_db", 0)
                                 + .12 * score.get("100_200ms_share_mae_pp", 0) + 18 * score.get("premature_wet", 0))
            # 各组等权，避免较密集的连续耳位主宰模型选择。
            candidates.append((float(np.mean(list(errors.values()))), sampling, width, penalty, use_connection, errors, model))
    return min(candidates, key=lambda result: result[0]), [
        {"score": score, "sampling": mode, "width": width, "penalty": penalty,
         "with_connectivity": use_connection, "validation_groups": errors}
        for score, mode, width, penalty, use_connection, errors, _ in candidates
    ]


def average_metrics(results):
    methods = ("learned", "analytic_tail", "oracle_controls")
    keys = ("edc_rmse_db", "gain_mae_db", "100_200ms_share_mae_pp", "stereo_balance_mae",
            "premature_wet", "premature_dry")
    return {
        model: {
            key: float(np.mean(values))
            for key in keys
            if (values := [case["results"][model][key] for case in results if key in case["results"][model]])
        }
        for model in methods
    }


def summarize(cases, old_model, model):
    if not cases:
        return {}
    before = metrics(cases, old_model)["examples"]
    after = metrics(cases, model)["examples"]
    differences = [
        item["results"]["learned"]["edc_rmse_db"] - base["results"]["learned"]["edc_rmse_db"]
        for base, item in zip(before, after, strict=True) if "edc_rmse_db" in item["results"]["learned"]
    ]
    return {
        "count": len(cases), "maps": len({row.get("map", legacy_map(row)) for row in cases}),
        "wet_cases": len(differences), "improved_edc": sum(delta < 0 for delta in differences),
        "old": average_metrics(before), "new": average_metrics(after),
    }


def trajectory_metrics(cases, model, alpha):
    values = defaultdict(list)
    by_map = defaultdict(list)
    for row in cases:
        by_map[row["map"]].append(row)
    for route in by_map.values():
        route.sort(key=lambda item: int(item["step"]))
        previous_target = previous_estimate = previous_controls = None
        for row in route:
            step = int(row["step"])
            current = predict(for_model(row, model), model)
            if previous_controls is not None:
                current = previous_controls + alpha * (current - previous_controls)
            estimate = np.zeros_like(row["target"]) if row["dry_geometry"] else reconstruct(current)
            reference = row["target"]
            power = lambda e: float(np.sum(e * GATE[:, None, None]**2))
            share_mask = (TIMES >= .10) & (TIMES < .20)
            share = lambda e: 100 * power(e * share_mask[:, None, None]) / max(power(e), 1e-14)
            if previous_target is not None:
                # 最后一跳还改变了位置，只把原地关门的第四步计入门状态误差。
                kind = "door_close" if step == 4 else "reopen_and_move" if step == 7 else "walk"
                td = 10 * np.log10(max(power(reference), 1e-14) / max(power(previous_target), 1e-14))
                md = 10 * np.log10(max(power(estimate), 1e-14) / max(power(previous_estimate), 1e-14))
                values[kind].append((abs(td - md), abs(share(reference) - share(previous_target)
                                                      - share(estimate) + share(previous_estimate)), abs(td), abs(md)))
            previous_target, previous_estimate, previous_controls = reference, estimate, current
    return {
        kind: dict(zip(("gain_delta_mae_db", "100_200ms_delta_mae_pp", "reference_gain_change_abs_db",
                        "predicted_gain_change_abs_db"), map(float, np.mean(block, axis=0)), strict=True), count=len(block))
        for kind, block in values.items()
    }


def unsupported_route_check(cases, model):
    """检查把低预算未见到的通路直接静音会造成什么损失，不修改导出的模型。"""
    counts = {"reference_dry": 0, "reference_wet": 0, "model_false_wet": 0, "guard_false_wet": 0,
              "model_false_dry": 0, "guard_false_dry": 0}
    for row in cases:
        connection = row["connection"]
        if len(connection) != 4:
            continue
        estimate = candidate_profiles(row, model)["learned"]
        target_wet = np.sum(row["target"] * GATE[:, None, None]**2) >= 1e-8
        model_wet = np.sum(estimate * GATE[:, None, None]**2) >= 1e-8
        has_evidence = np.any(connection[:2] > 0) or row["sparse"].sum() > 1e-12
        guard_wet = model_wet and has_evidence
        counts["reference_wet" if target_wet else "reference_dry"] += 1
        if target_wet:
            counts["model_false_dry"] += int(not model_wet)
            counts["guard_false_dry"] += int(not guard_wet)
        else:
            counts["model_false_wet"] += int(model_wet)
            counts["guard_false_wet"] += int(guard_wet)
    return counts


def export_weights(output, model, listening):
    with (output / "model.bin").open("wb") as target:
        target.write(struct.pack("<3i", model[2].shape[0], model[2].shape[1], model[4].shape[1]))
        for layer in model:
            target.write(layer.tobytes())
    check = np.asarray([for_model(row, model) for row in listening], dtype="<f4")
    np.column_stack((check, predict(check, model))).astype("<f4").tofile(output / "crosscheck.f32")


def export_model(output, model, listening, raw):
    export_weights(output, model, listening)
    audio_pack(listening, raw, output, model, 335833)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original_data", type=Path)
    parser.add_argument("new_data", type=Path)
    parser.add_argument("listening_raw", type=Path)
    parser.add_argument("old_model", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    old_rows = read_examples(args.original_data, args.listening_raw)
    new_rows = read_examples(args.new_data, args.listening_raw)
    verify_splits(old_rows + new_rows)
    original = lambda split: [row for row in old_rows if row["split"] == split]
    added = lambda split: [row for row in new_rows if row["split"] == split]
    train = original("train") + added("train")
    validation_layouts = [row for row in added("validation")
                          if not row["kind"].startswith(("vanilla-", "world-")) and row["kind"] != "portal-walk"]
    validation_structures = [row for row in added("validation") if row["kind"].startswith("vanilla-")]
    validation_walks = [row for row in added("validation") if row["kind"] == "portal-walk"]
    validation_world = [row for row in added("validation") if row["kind"].startswith("world-")]
    validation = {"original": original("validation"), "layouts": validation_layouts,
                  "vanilla": validation_structures, "movement": validation_walks}
    if validation_world:
        validation["world"] = validation_world
    (score, sampling, width, penalty, use_connection, _, model), candidates = select_training(train, validation)
    old = read_model(args.old_model)
    heldout = {
        "original": original("test"),
        "original_mirrored": [reflect(row, True, False) for row in original("test")],
        "new_layouts": added("newtest"),
        "unseen_layout_families": [row for row in added("oodeval") if not row["kind"].startswith("vanilla-")],
        "unseen_vanilla_families": [row for row in added("oodeval") if row["kind"].startswith("vanilla-")],
        "natural_world": added("worldtest"),
        "natural_world_fresh": added("worldfresh"),
        "new_trajectories": added("dynamic"),
        "listening": original("listening"),
    }
    summary = {key: summarize(group, old, model) for key, group in heldout.items()}
    cuts = defaultdict(list)
    for group in ("unseen_layout_families", "unseen_vanilla_families", "natural_world", "natural_world_fresh", "new_trajectories"):
        for row in heldout[group]:
            cuts[row["kind"]].append(row)
    best_alpha = min((.35, .55, .75, 1.0), key=lambda alpha: sum(
        row["gain_delta_mae_db"] + .07 * row["100_200ms_delta_mae_pp"]
        for row in trajectory_metrics(validation_walks, model, alpha).values()
    ))
    diagnostic = {
        "old_raw": trajectory_metrics(added("dynamic"), old, 1),
        "new_raw": trajectory_metrics(added("dynamic"), model, 1),
        "new_validation_alpha": best_alpha,
        "new_validation_smoothing": trajectory_metrics(added("dynamic"), model, best_alpha),
    }
    args.output.mkdir(parents=True, exist_ok=True)
    report = {
        "train": {"cases": len(train), "maps": len({row.get("map", legacy_map(row)) for row in train}),
                  "counts": dict(Counter(row["kind"] for row in train)),
                  "mirrors_augment_within_split": True},
        "model": {"width": width, "penalty": penalty, "validation_score": score, "sampling": sampling,
                  "with_connectivity": use_connection},
        "candidates": candidates,
        "test": summary,
        "test_detail": {kind: summarize(cases, old, model) for kind, cases in cuts.items()},
        "motion": diagnostic,
        "unsupported_route_diagnostic": {key: unsupported_route_check(cases, model) for key, cases in (
            ("validation", added("validation")), ("unseen_vanilla", heldout["unseen_vanilla_families"]),
            ("natural_world", heldout["natural_world"]), ("natural_world_fresh", heldout["natural_world_fresh"]),
        ) if cases},
    }
    (args.output / "generalization.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    export_model(args.output, model, original("listening"), args.listening_raw)
    print(json.dumps({"train": report["train"], "model": report["model"],
                      "test": {key: {name: group[name]["learned"] for name in ("old", "new")}
                               for key, group in summary.items() if group}, "motion": diagnostic},
                     indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
