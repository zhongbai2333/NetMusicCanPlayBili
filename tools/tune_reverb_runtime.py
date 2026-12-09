#!/usr/bin/env python3
"""保留 72→48→40 的运行格式，补训大厅材质并按独立地图和游戏电平评估。"""

import argparse
import json
from pathlib import Path

import numpy as np

from evaluate_reverb_connectivity import wet_power
from evaluate_reverb_generalization import augment, read_model, verify_splits
from train_reverb_envelope import for_model, inspect_profile, predict, read_examples, reconstruct
from train_reverb_gap import fine_tune, references, render_listening, route_splits
from train_reverb_observation import DATASETS, export_audio_case, load_observations, replace_inputs


def runtime_energy(profile):
    """与 Java 脉冲的统一校准近似对齐，保留原始形状和频段比例。"""
    return -.12 * np.expm1(-480 * wet_power(profile) / (64 * .12))


def raw_prediction(row, model):
    # 游戏没有使用离线连通审计来屏蔽结果。
    return reconstruct(predict(for_model(row, model), model))


def replay_targets(rows, installed):
    """旧场景以已部署预测为主，保留一部分高采样目标约束。"""
    replay = []
    for row in rows:
        original = predict(for_model(row, installed), installed)
        replay.append(dict(row, y=.80 * original + .20 * row["y"],
                           target=.80 * reconstruct(original) + .20 * row["target"]))
    return replay


def large_enclosed_hall(row):
    """与 Java 的大厅选择一致，只使用原有的 72 项观测。"""
    if row["connection"][0] <= .5:
        return False
    directions = row["x"][4:28].reshape(6, 4)
    hits = directions[:, 1].astype(float)
    free = directions[:, 0].astype(float) + hits - 1
    return hits.sum() >= 4.8 and 56 * free.sum() >= 9 * hits.sum()


def compare(rows, model, hall_model=None):
    shape = []
    gains = []
    late = []
    wet_misses = 0
    false_wet = 0
    hall_uses = 0
    paired = {}
    for row in rows:
        target = row["target"]
        specialize = hall_model is not None and large_enclosed_hall(row)
        hall_uses += int(specialize)
        predicted = raw_prediction(row, hall_model if specialize else model)
        real_energy = runtime_energy(target)
        predicted_energy = runtime_energy(predicted)
        profile = inspect_profile(target, predicted)
        if "premature_dry" in profile:
            gains.append(abs(10 * np.log10(max(1e-12, predicted_energy) / real_energy)))
            shape.append(profile["edc_rmse_db"])
            late.append(profile["100_200ms_share_mae_pp"])
            wet_misses += int(profile["premature_dry"])
        else:
            false_wet += int(profile["premature_wet"])
        if row["kind"] == "large-hall":
            paired.setdefault(row["map"], {})[row["condition"]] = (real_energy, predicted_energy)
    gaps = []
    for materials in paired.values():
        if "wool" not in materials or "stone" not in materials:
            continue
        stone = np.maximum(materials["stone"], 1e-12)
        wool = np.maximum(materials["wool"], 1e-12)
        ref, modeled = 10 * np.log10(stone / wool)
        gaps.append((ref, modeled))
    gain = float(np.mean(gains)) if gains else 0
    decay = float(np.mean(shape)) if shape else 0
    early_share = float(np.mean(late)) if late else 0
    summary = {
        "cases": len(rows), "hall_model_uses": hall_uses, "gain_mae_db": gain, "decay_rmse_db": decay,
        "early_share_mae_pp": early_share, "false_wet": false_wet, "false_dry": wet_misses,
        "score": gain + .40 * decay + .12 * early_share + 18 * (false_wet + wet_misses) / len(rows),
    }
    if gaps:
        contrasts = np.array(gaps)
        summary["wool_stone_contrast_mae_db"] = float(np.mean(np.abs(contrasts[:, 0] - contrasts[:, 1])))
        summary["wool_stone_reference_db"] = float(contrasts[:, 0].mean())
        summary["wool_stone_model_db"] = float(contrasts[:, 1].mean())
    return summary


def choose(validation):
    baseline = validation["installed"]

    def score(name):
        groups = validation[name]
        changes = [groups[domain]["score"] - baseline[domain]["score"] for domain in groups if domain != "materials"]
        material = groups["materials"]
        before = baseline["materials"]
        return float(np.mean(changes)) + .55 * (material["score"] - before["score"]) + .20 * (
            material["wool_stone_contrast_mae_db"] - before["wool_stone_contrast_mae_db"])

    accepted = [name for name, groups in validation.items()
                if all(groups[domain]["score"] <= baseline[domain]["score"] + .65
                       for domain in groups if domain != "materials")]
    return min(accepted, key=score)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dataset", type=Path)
    parser.add_argument("observations", type=Path)
    parser.add_argument("materials", type=Path)
    parser.add_argument("listening_raw", type=Path)
    parser.add_argument("installed_model", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--fresh-structures", type=Path)
    parser.add_argument("--hall-candidate", type=Path)
    parser.add_argument("--hall-confirm", type=Path)
    args = parser.parse_args()
    corpus, observations, _ = load_observations(
        args.dataset, args.observations, args.listening_raw, ("reserve-reverse",))
    measured = observations["reserve-reverse"]
    original, broad, old_routes, new_routes = (replace_inputs(corpus[name], measured) for name in DATASETS)
    halls = read_examples(args.materials, args.listening_raw)
    fresh = read_examples(args.fresh_structures, args.listening_raw) if args.fresh_structures else []
    confirmation = read_examples(args.hall_confirm, args.listening_raw) if args.hall_confirm else []
    if args.hall_candidate and not confirmation:
        parser.error("大厅候选需要独立确认组")
    verify_splits(original + broad + old_routes + new_routes + halls + fresh + confirmation)
    routes, duplicates = route_splits(old_routes, new_routes)
    established = [row for row in original + broad + routes if row["split"] in ("train", "route-train", "gap-train")]
    material_train = [row for row in halls if row["split"] == "train"]
    validation = {
        "structures": [row for row in broad if row["split"] == "validation" and not row["kind"].startswith("world-")],
        "terrain": [row for row in broad if row["split"] == "validation" and row["kind"].startswith("world-")],
        "old_routes": [row for row in routes if row["split"] == "route-validation"],
        "new_routes": [row for row in routes if row["split"] == "gap-validation"],
        "materials": [row for row in halls if row["split"] == "validation"],
    }
    if fresh:
        validation["fresh_structures"] = [row for row in fresh if row["split"] == "validation"]

    installed = read_model(args.installed_model)
    models = {"installed": installed}
    # 从用户已试听的权重开始，小步调优，避免把新增大厅当成整个训练分布。
    if args.hall_candidate:
        models["hall-candidate"] = read_model(args.hall_candidate)
    elif fresh:
        replay = replay_targets(augment(established), installed)
        material_views = augment(material_train)
        for repeats, strength, epochs, frozen in ((2, .06, 12, False), (3, .08, 20, False),
                                                  (4, .10, 24, False), (3, .08, 24, True),
                                                  (5, .10, 32, True)):
            name = f"anchor-{repeats}-{strength:.2f}-{epochs}-{'head' if frozen else 'full'}"
            fitted = fine_tune(replay + material_views * repeats, installed, strength, 2, epochs, freeze_hidden=frozen)
            models[name] = fitted
            models[name + "-gentle"] = tuple((.55 * prior + .45 * layer).astype("<f4")
                                              for prior, layer in zip(installed, fitted, strict=True))
    else:
        augmented = augment(established)
        material_views = augment(material_train)
        for repeats, strength, epochs in ((2, .06, 12), (2, .10, 24), (4, .08, 20),
                                           (4, .15, 32), (6, .12, 28), (8, .10, 24)):
            name = f"material-{repeats}-energy-{strength:.2f}-{epochs}"
            models[name] = fine_tune(augmented + material_views * repeats, installed, strength, 2, epochs)

    def evaluate(rows, name):
        if name == "hall-candidate":
            return compare(rows, installed, models[name])
        return compare(rows, models[name])

    scores = {name: {domain: evaluate(rows, name) for domain, rows in validation.items()}
              for name in models}
    selected = choose(scores)
    # 留出场景只做一次验收。失败时保留安装权重，不从留出组倒挑另一个候选。
    repeated, batches = references([row for row in routes if row["split"] == "route-test"], args.dataset / "dataset")
    holdout = {
        "structures": [row for row in broad if row["split"] == "oodeval" and row["kind"].startswith("vanilla-")],
        "layouts": [row for row in broad if row["split"] == "oodeval" and not row["kind"].startswith("vanilla-")],
        "terrain": [row for row in broad if row["split"] in ("worldtest", "worldfresh")],
        "movement": [row for row in broad if row["split"] == "dynamic"],
        "old_routes_independent": repeated,
        "new_routes": [row for row in routes if row["split"] == "gap-test"],
        "materials": [row for row in halls if row["split"] == "test"],
    }
    if fresh:
        holdout["fresh_structures"] = [row for row in fresh if row["split"] == "test"]
    if confirmation:
        holdout["hall_confirmation"] = confirmation
    test = {domain: {name: evaluate(rows, name) for name in dict.fromkeys(("installed", selected))}
            for domain, rows in holdout.items()}
    regressions = [domain for domain, result in test.items()
                   if result[selected]["score"] > result["installed"]["score"] + .65]
    material = test["materials"]
    material_pass = (material[selected]["gain_mae_db"] < material["installed"]["gain_mae_db"]
                     and material[selected]["wool_stone_contrast_mae_db"]
                     <= material["installed"]["wool_stone_contrast_mae_db"] + .5)
    if confirmation:
        check = test["hall_confirmation"]
        material_pass &= (check[selected]["decay_rmse_db"] < check["installed"]["decay_rmse_db"]
                          and check[selected]["gain_mae_db"] <= check["installed"]["gain_mae_db"] + .25
                          and check[selected]["hall_model_uses"] > 0)
    args.output.mkdir(parents=True, exist_ok=True)
    if selected == "hall-candidate":
        edge_case = next((row for row in confirmation if row["condition"] == "wool" and large_enclosed_hall(row)), None)
        gap = render_listening(args.output, edge_case, {
            "游戏内原权重": lambda row: raw_prediction(row, installed),
            "大厅专用候选": lambda row: raw_prediction(row, models[selected]),
            "独立高采样参考": lambda row: row["target"],
        }, []) | {"case": edge_case["id"]} if edge_case else None
    elif selected != "installed":
        listening = [row for row in original if row["split"] == "listening"]
        export_audio_case(args.output / "candidate", models[selected], listening, args.listening_raw)
        edge_case = next(row for row in repeated if row["id"] == "acoustic-route-53-open")
        gap = render_listening(args.output, edge_case, {
            "游戏内原权重": lambda row: raw_prediction(row, installed),
            "材质微调候选": lambda row: raw_prediction(row, models[selected]),
            "独立高采样参考": lambda row: row["target"],
        }, batches[edge_case["id"]]) | {"case": edge_case["id"]}
    else:
        gap = None
    report = {"selected_on_validation": selected, "eligible_for_packaging": selected != "installed" and material_pass and not regressions,
              "established_training_cases": len(established), "material_training_cases": len(material_train),
              "duplicate_routes_excluded": duplicates, "regressions": regressions, "material_pass": material_pass,
              "validation": scores, "heldout": test, "listening": gap}
    (args.output / "report.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(json.dumps({key: report[key] for key in (
        "selected_on_validation", "eligible_for_packaging", "established_training_cases",
        "material_training_cases", "regressions", "heldout")}, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
