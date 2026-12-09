#!/usr/bin/env python3
"""评估复杂通路的尾音模型，按地图选择权重，并导出动态试听。"""

import argparse
from collections import Counter
import csv
import json
from pathlib import Path

import numpy as np
from scipy.ndimage import gaussian_filter1d

from evaluate_reverb_generalization import augment, export_model, model_fit, read_model, trajectory_metrics, verify_splits
from render_reverb_listening import (
    LATE_RAMP, LATE_START, RATE, add_impulse_source, convolve, fade_in,
    noise_bands, synthesize_ir, write_pcm24,
)
from train_reverb_envelope import (
    GEOMETRY_FEATURES, GATE, TIMES, analytic_tail, controls, for_model, inspect_profile, predict, read_examples,
    reconstruct,
)


def estimate(row, model):
    if row["dry_geometry"]:
        return np.zeros_like(row["target"])
    return reconstruct(predict(for_model(row, model), model))


def wet_power(profile):
    return float(np.sum(profile * GATE[:, None, None]**2))


def profile_from_file(path):
    return np.fromfile(path, dtype="<f4").reshape(len(TIMES), 2, 3)


def snapshot(rows, plans):
    details = []
    for row in rows:
        details.append({
            "id": row["id"],
            "kind": row["kind"],
            "condition": row["condition"],
            "reference_power": wet_power(row["target"]),
            "methods": {
                name: inspect_profile(row["target"], function(row))
                for name, function in plans.items()
            },
        })
    summary = {}
    for name in plans:
        samples = [row["methods"][name] for row in details]
        wet = [sample for sample in samples if "premature_dry" in sample]
        summary[name] = {
            "false_wet": int(sum(row.get("premature_wet", 0) for row in samples)),
            "false_dry": int(sum(row["premature_dry"] for row in wet)),
        }
        for key in ("edc_rmse_db", "gain_mae_db", "100_200ms_share_mae_pp"):
            if wet:
                summary[name][key] = float(np.mean([row[key] for row in wet]))
    return {"count": len(rows), "reference_wet": sum(row["reference_power"] >= 1e-8 for row in details),
            "summary": summary, "cases": details}


def validation_loss(rows, model, audits):
    # 已交给几何判断的样本不会影响权重选择。
    rows = [row for row in rows if not sealed(row, audits)]
    result = snapshot(rows, {"learned": lambda row: estimate(row, model)})
    values = result["summary"]["learned"]
    return values["edc_rmse_db"] + .45 * values["gain_mae_db"] + .12 * values["100_200ms_share_mae_pp"] + (
        18 * (values["false_wet"] + values["false_dry"]) / len(rows))


def proof_active(row, audits):
    return audits.get(row["id"], {}).get("proof_active") == "true"


def sealed(row, audits):
    return proof_active(row, audits) and audits[row["id"]]["route"] == "SEALED"


def with_extra(row, model, folder, audits):
    info = audits.get(row["id"])
    if info is None or int(info["extra_nanos"]) == 0:
        return estimate(row, model)
    path = folder / (row["id"] + "-deeper.f32")
    expanded = profile_from_file(path)
    if wet_power(expanded) < 1e-8:
        return estimate(row, model)
    pooled = (row["sparse"] + 4 * expanded) / 5
    return estimate(dict(row, dry_geometry=False, x=np.r_[row["x"][:GEOMETRY_FEATURES], controls(pooled)]), model)


def receiver_audit(folder):
    results = {}
    for path in sorted(folder.glob("*-receiver-*-*.f32")):
        case, label = path.stem.split("-receiver-")
        values = gaussian_filter1d(profile_from_file(path), .85, axis=0, mode="constant")
        results.setdefault(case, {})[label] = wet_power(values)
    return results


def render_switch(rows, output, model, previous, audits):
    # 双弯道弱尾音压力样本。相同声源、增益和噪声，输出独听的晚期声，不受干声差异干扰。
    source = np.tile(add_impulse_source(), 2)
    pulse_noise = noise_bands(len(TIMES) * RATE // 100)
    gate = fade_in(np.arange(len(pulse_noise)) / RATE, LATE_START, LATE_RAMP)[:, None]
    timeline = np.arange(source.size) / RATE
    opening = 1 - fade_in(timeline, 4.15, .12) + fade_in(timeline, 8.30, .12)
    mixes = {}
    for name, choose in (
        ("高采样参考", lambda row: row["target"]),
        ("上一轮 MLP", lambda row: estimate(row, previous)),
        ("本轮 MLP 和封闭判定",
         lambda row: np.zeros_like(row["target"]) if sealed(row, audits) else estimate(row, model)),
    ):
        ir = [synthesize_ir(TIMES, choose(row), pulse_noise) * gate for row in rows]
        mixes[name] = (convolve(source * opening, ir[0]) + convolve(source * (1 - opening), ir[1]))
    gain = .76 / max(np.max(np.abs(audio)) for audio in mixes.values())
    names = list(mixes)
    np.random.default_rng(175462).shuffle(names)
    for code, name in zip("ABC", names, strict=True):
        write_pcm24(output / f"switch-{code}.wav", gain * mixes[name])
    (output / "switch-key.txt").write_text(
        "\n".join(f"{code}  {name}" for code, name in zip("ABC", names, strict=True)) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path)
    parser.add_argument("generalization", type=Path)
    parser.add_argument("connectivity", type=Path)
    parser.add_argument("listening_raw", type=Path)
    parser.add_argument("previous_model", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    original, generalization, connectivity = (
        read_examples(folder, args.listening_raw) for folder in (args.original, args.generalization, args.connectivity))
    with (args.connectivity / "routes.csv").open(encoding="utf-8") as source:
        audits = {row["id"]: row for row in csv.DictReader(source)}
    verify_splits(original + generalization + connectivity)
    retained_maps, observations = set(), set()
    for split in ("route-test", "route-validation", "route-train"):
        for row in connectivity:
            if row["split"] != split or row["condition"] != "open":
                continue
            signature = (row["x"][:GEOMETRY_FEATURES].tobytes(), row["sparse"].tobytes())
            if signature in observations:
                continue
            observations.add(signature)
            retained_maps.add(row["map"])
    duplicates = sorted({row["map"] for row in connectivity} - retained_maps)
    connectivity = [row for row in connectivity if row["map"] in retained_maps]
    previous = read_model(args.previous_model)
    train = [row for row in original + generalization + connectivity if row["split"] in ("train", "route-train")]
    validation = {
        "original": [row for row in original if row["split"] == "validation"],
        "structures": [row for row in generalization if row["split"] == "validation" and not row["kind"].startswith("world-")],
        "routes": [row for row in connectivity if row["split"] == "route-validation"],
    }
    augmented = augment(train)
    candidates = {"previous": previous}
    for width, penalty in ((24, .018), (32, .025)):
        for connected in (False, True):
            name = f"paired-{width}-{'72' if connected else '68'}"
            candidates[name] = model_fit(augmented, width, penalty, 841, connected)
    scores = {name: {label: validation_loss(rows, weights, audits) for label, rows in validation.items()}
              for name, weights in candidates.items()}
    selected = min(scores, key=lambda name: np.mean(list(scores[name].values())))
    model = candidates[selected]

    evaluate = {
        "route_holdout": [row for row in connectivity if row["split"] == "route-test"],
        "terrain_original": [row for row in generalization if row["split"] == "worldtest"],
        "terrain_fresh": [row for row in generalization if row["split"] == "worldfresh"],
        "original": [row for row in original if row["split"] == "test"],
        "unseen_layout_families": [row for row in generalization if row["split"] == "oodeval"
                                   and not row["kind"].startswith("vanilla-")],
        "unseen_vanilla_families": [row for row in generalization if row["split"] == "oodeval"
                                    and row["kind"].startswith("vanilla-")],
        "movement": [row for row in generalization if row["split"] == "dynamic"],
        "listening": [row for row in original if row["split"] == "listening"],
    }
    plans = {
        "analytic_tail": analytic_tail,
        "reference_controls": lambda row: reconstruct(row["y"]),
        "previous": lambda row: estimate(row, previous),
        "previous_no_evidence_mute": lambda row: np.zeros_like(row["target"])
        if proof_active(row, audits) else estimate(row, previous),
        "previous_with_sealed_proof": lambda row: np.zeros_like(row["target"])
        if sealed(row, audits) else estimate(row, previous),
        "selected": lambda row: estimate(row, model),
        "selected_with_sealed_proof": lambda row: np.zeros_like(row["target"])
        if sealed(row, audits) else estimate(row, model),
        "selected_with_sealed_proof_and_extra_rays": lambda row: np.zeros_like(row["target"])
        if sealed(row, audits) else with_extra(row, model, args.connectivity, audits),
    }
    results = {name: snapshot(rows, plans) for name, rows in evaluate.items() if rows}
    timing = {}
    for group, rows in evaluate.items():
        active = [audits[row["id"]] for row in rows if proof_active(row, audits)]
        if active:
            timing[group] = {
                "active": len(active),
                "route_counts": Counter(row["route"] for row in active),
                "proof_p50_ms": float(np.median([int(row["proof_nanos"]) / 1e6 for row in active])),
                "proof_p95_ms": float(np.percentile([int(row["proof_nanos"]) / 1e6 for row in active], 95)),
                "proof_max_reads": max(int(row["proof_reads"]) for row in active),
                "deeper_cases": sum(int(row["extra_nanos"]) > 0 for row in active),
                "deeper_positive": sum(wet_power(profile_from_file(args.connectivity / (row["id"] + "-deeper.f32"))) >= 1e-8
                                       for row in active if int(row["extra_nanos"]) > 0),
            }
    args.output.mkdir(parents=True, exist_ok=True)
    transitions = {name: trajectory_metrics(evaluate["movement"], weights, 1)
                   for name, weights in (("previous", previous), ("selected", model))}
    report = {"selected": selected, "validation": scores, "train_cases": len(train),
              "duplicate_route_layouts": duplicates, "timing": timing,
              "receiver_audit": receiver_audit(args.connectivity), "transitions": transitions, "held_out": results}
    (args.output / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    export_model(args.output, model, evaluate["listening"], args.listening_raw)
    stereo_test = {row["id"]: row for row in evaluate["route_holdout"]}
    render_switch([stereo_test[f"acoustic-route-53-{state}"] for state in ("open", "sealed")],
                  args.output, model, previous, audits)
    print(json.dumps({**report, "held_out": {key: group["summary"] for key, group in results.items()}}, indent=2))


if __name__ == "__main__":
    main()
