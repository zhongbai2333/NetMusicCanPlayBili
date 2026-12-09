#!/usr/bin/env python3
"""训练分频混响包络，用同一合成器导出留出场景的盲听对照。"""

import argparse
import csv
import json
import struct
from pathlib import Path

import numpy as np
from scipy.ndimage import gaussian_filter1d
from scipy.signal import resample_poly

from render_reverb_listening import (
    LATE_RAMP,
    LATE_START,
    RATE,
    add_impulse_source,
    convolve,
    decay_db,
    energy,
    fade_in,
    get_reference,
    noise_bands,
    open_pcm,
    synthesize_ir,
    write_pcm24,
)


EDGES = np.array([.05, .10, .15, .20, .28, .40, .60, .90, 1.30, 1.80, 2.35])
CENTERS = (EDGES[1:] + EDGES[:-1]) / 2
TIMES = (np.arange(235) + .5) / 100
GATE = fade_in(TIMES, LATE_START, LATE_RAMP)
FLOOR = 1e-9
GEOMETRY_FEATURES = 28
ENERGY_CONTROLS = CENTERS.size * 3


def controls(profile):
    """每段存三频对数能量密度，并存左右能量偏向。"""
    densities = []
    pans = []
    for left, right in zip(EDGES[:-1], EDGES[1:], strict=True):
        values = profile[(TIMES >= left) & (TIMES < right)].mean(axis=0)
        densities.append(np.log1p(values.sum(axis=0) / FLOOR))
        pans.append((values[1].sum() - values[0].sum()) / max(FLOOR, values.sum()))
    return np.concatenate((np.asarray(densities).ravel(), pans))


def reconstruct(output):
    levels = np.clip(output[:ENERGY_CONTROLS], 0, 16).reshape(-1, 3)
    totals = np.column_stack([
        np.expm1(np.interp(TIMES, CENTERS, band)) * FLOOR for band in levels.T
    ])
    pan = np.clip(np.interp(TIMES, CENTERS, output[ENERGY_CONTROLS:]), -.76, .76)
    result = np.stack((totals * ((1 - pan)[:, None] / 2), totals * ((1 + pan)[:, None] / 2)), axis=1)
    return result


def read_examples(folder, listening_raw):
    with (folder / "manifest.csv").open(encoding="utf-8") as table:
        rows = list(csv.DictReader(table))
    for row in rows:
        stem = row["id"]
        record = np.fromfile(folder / f"{stem}-input.f32", dtype="<f4")
        feature_count = record.size - len(TIMES) * 6
        if feature_count not in (GEOMETRY_FEATURES, GEOMETRY_FEATURES + 4):
            raise ValueError(f"尾音特征尺寸无效 {stem}")
        geometry = record[:GEOMETRY_FEATURES]
        row["connection"] = record[GEOMETRY_FEATURES:feature_count]
        sparse = record[feature_count:].reshape(-1, 2, 3)
        if row["split"] == "listening":
            _, a, b = get_reference(listening_raw / f"{row['condition']}-reference.csv")
            target = (a + b) / 2
        else:
            target = np.fromfile(folder / f"{stem}-target.f32", dtype="<f4").reshape(-1, 2, 3)
            target = gaussian_filter1d(target, .85, axis=0, mode="constant")
        if target.shape != (len(TIMES), 2, 3) or not np.isfinite(record).all() or not np.isfinite(target).all():
            raise ValueError(f"尾音数据损坏 {stem}")
        row["x"] = np.concatenate((geometry, controls(sparse)))
        row["y"] = controls(target)
        row["target"] = target
        row["sparse"] = sparse
        row["dry_geometry"] = bool(sparse.sum() < 1e-11 and geometry[5::4].mean() < .55)
    return rows


def normalize_input(train):
    x = np.vstack([row["x"] for row in train])
    mu = x.mean(axis=0)
    inverse_scale = 1 / np.maximum(x.std(axis=0), np.r_[np.full(GEOMETRY_FEATURES, .06),
                                     np.full(ENERGY_CONTROLS, .65), np.full(len(CENTERS), .14),
                                     np.full(x.shape[1] - GEOMETRY_FEATURES - ENERGY_CONTROLS - len(CENTERS), .10)])
    return mu, inverse_scale


def mlp_fit(x, y, hidden, penalty, seed, loss_weights=None):
    """单隐层 ReLU，用固定分组和 Adam 拟合标准化的目标。"""
    rng = np.random.default_rng(seed)
    first = rng.normal(0, np.sqrt(2 / x.shape[1]), size=(x.shape[1], hidden))
    second = rng.normal(0, .05, size=(hidden, y.shape[1]))
    params = [first, np.zeros(hidden), second, np.zeros(y.shape[1])]
    moving = [np.zeros_like(p) for p in params]
    squares = [np.zeros_like(p) for p in params]
    step = 0
    for _ in range(180):
        order = rng.permutation(len(x))
        for indices in np.array_split(order, 5):
            a = x[indices]
            h = np.maximum(0, a @ first + params[1])
            gradient = h @ second + params[3] - y[indices]
            if loss_weights is not None:
                gradient *= loss_weights[indices]
            gradient /= len(indices)
            back = (gradient @ second.T) * (h > 0)
            derivatives = [a.T @ back + penalty * first, back.sum(axis=0),
                           h.T @ gradient + penalty * second, gradient.sum(axis=0)]
            step += 1
            for p, delta, mean, square in zip(params, derivatives, moving, squares, strict=True):
                mean[:] = .9 * mean + .1 * delta
                square[:] = .999 * square + .001 * delta**2
                p -= .003 * (mean / (1 - .9**step)) / (np.sqrt(square / (1 - .999**step)) + 1e-8)
    return params


def predict(x, model):
    mu, inverse_scale, first, bias, second, output_bias = model
    return np.maximum(0, (x - mu) * inverse_scale @ first + bias) @ second + output_bias


def for_model(row, model):
    """旧版与新版共享前 68 项特征，新版还可读取几何连通证据。"""
    values = row["x"]
    extra = len(model[0]) - len(values)
    if extra == 0:
        return values
    if extra != len(row["connection"]) or extra != 4:
        raise ValueError(f"模型和观测特征不兼容 {row['id']}")
    return np.concatenate((values, row["connection"]))


def analytic_tail(row):
    """从首段自由程和材料保留率估计尾段，给学习方案一个无训练对照。"""
    values = row["x"]
    output = values[GEOMETRY_FEATURES:].copy()
    if row["dry_geometry"]:
        return np.zeros_like(row["target"])
    directions = values[4:GEOMETRY_FEATURES].reshape(6, 4)
    hit = directions[:, 1]
    if hit.sum() == 0:
        return reconstruct(output)
    distance = 56 * (directions[:, 0] + hit - 1).sum() / hit.sum()
    low, high = directions[:, 2:4].mean(axis=0)
    survival = np.clip([low, np.sqrt(low * high), high], .01, .99)
    seconds = np.clip(-6 * np.log(10) * max(.3, 1.55 * distance) / (343 * np.log(survival)), .08, 4)
    levels = output[:ENERGY_CONTROLS].reshape(-1, 3)
    pan = output[ENERGY_CONTROLS:]
    for band in range(3):
        density = np.expm1(levels[:, band])
        valid = (CENTERS <= .28) & (density >= max(1, density.max() * .003))
        if np.any(valid):
            anchor = np.flatnonzero(valid)[-1]
            tail = density[anchor] * np.exp(-np.log(1e6) * (CENTERS[anchor + 1:] - CENTERS[anchor]) / seconds[band])
            levels[anchor + 1:, band] = np.log1p(tail)
    anchors = np.flatnonzero((CENTERS <= .28) & (levels.max(axis=1) > 1))
    if anchors.size:
        pan[anchors[-1]+1:] = pan[anchors[-1]]
    return reconstruct(output)


def candidate_profiles(row, model):
    if row["dry_geometry"]:
        learned = np.zeros_like(row["target"])
    else:
        learned = reconstruct(predict(for_model(row, model), model))
    return {
        "sparse": reconstruct(row["x"][GEOMETRY_FEATURES:]),
        "analytic_tail": analytic_tail(row),
        "learned": learned,
        "oracle_controls": reconstruct(row["y"]),
    }


def inspect_profile(target, other):
    wet = target * GATE[:, None, None]**2
    prediction = other * GATE[:, None, None]**2
    true_power = wet.sum()
    estimated_power = prediction.sum()
    dry = true_power < 1e-8
    estimated_dry = estimated_power < 1e-8
    if dry:
        return {"premature_wet": float(not estimated_dry)}
    band_distance = []
    for band in range(wet.shape[2]):
        actual = decay_db(wet[:, :, band].sum(axis=1))
        estimate = decay_db(prediction[:, :, band].sum(axis=1))
        use = (TIMES >= .075) & (actual >= -32)
        if np.any(use):
            band_distance.append(np.sqrt(np.mean((actual[use] - estimate[use])**2)))
    window = (TIMES >= .10) & (TIMES < .20)
    return {
        "edc_rmse_db": float(np.mean(band_distance)) if band_distance else 0.0,
        "gain_mae_db": float(abs(10 * np.log10(max(1e-12, estimated_power) / true_power))),
        "100_200ms_share_mae_pp": float(100 * abs(prediction[window].sum() / max(estimated_power, 1e-12)
                                                - wet[window].sum() / true_power)),
        "stereo_balance_mae": float(abs(prediction[:, 1, :].sum() / max(estimated_power, 1e-12)
                                       - wet[:, 1, :].sum() / true_power)),
        "premature_dry": float(estimated_dry),
    }


def metrics(rows, model):
    details = []
    for row in rows:
        results = {name: inspect_profile(row["target"], value)
                   for name, value in candidate_profiles(row, model).items()}
        details.append({"id": row["id"], "kind": row["kind"], "condition": row["condition"], "results": results})
    by_model = {}
    for name in details[0]["results"]:
        aggregate = {}
        for key in {key for row in details for key in row["results"][name]}:
            values = [row["results"][name][key] for row in details if key in row["results"][name]]
            aggregate[key] = float(np.mean(values))
        by_model[name] = aggregate
    return {"count": len(rows), "aggregate": by_model, "examples": details}


def select_model(train, validation):
    baseline, scale = normalize_input(train)
    x = (np.vstack([row["x"] for row in train]) - baseline) * scale
    y = np.vstack([row["y"] for row in train])
    y_mean = y.mean(axis=0)
    y_scale = np.maximum(y.std(axis=0), np.r_[np.full(ENERGY_CONTROLS, .7), np.full(len(CENTERS), .10)])
    scored = []
    for hidden, penalty in ((16, .03), (24, .015), (32, .04)):
        first, bias, second, output_bias = mlp_fit(x, (y - y_mean) / y_scale, hidden, penalty, 841)
        model = tuple(np.asarray(part, dtype="<f4") for part in (
            baseline, scale, first, bias, second * y_scale, output_bias * y_scale + y_mean
        ))
        quality = metrics(validation, model)["aggregate"]["learned"]
        score = quality["edc_rmse_db"] + .45 * quality["gain_mae_db"] + .12 * quality["100_200ms_share_mae_pp"]
        scored.append((score, hidden, penalty, model))
    return min(scored, key=lambda candidate: candidate[0])


def audio_pack(rows, raw, output, model, seed):
    shared = open_pcm(raw / "common.f32")
    source = add_impulse_source()
    noise = noise_bands(shared.shape[0])
    noise.astype("<f4").tofile(output / "noise.f32")
    sample_gate = fade_in(np.arange(shared.shape[0]) / RATE, LATE_START, LATE_RAMP)[:, None]
    by_condition = {}
    for row in rows:
        condition = row["condition"]
        profiles = candidate_profiles(row, model)
        native = open_pcm(raw / f"{condition}-efx.f32") * sample_gate
        tails = {"native": native}
        for name in ("oracle_controls", "learned"):
            tails[name] = synthesize_ir(TIMES, profiles[name], noise) * sample_gate
        native_power = energy(native)
        if condition == "open":
            controls_for_java = np.concatenate((predict(for_model(row, model), model), [native_power]))
            controls_for_java.astype("<f4").tofile(output / "ir-input.f32")
        result = {}
        for name, tail in tails.items():
            if not np.isfinite(tail).all() or energy(tail) < 1e-12:
                raise ValueError(f"{condition} 的 {name} 尾音不可用")
            tail = tail * np.sqrt(native_power / energy(tail))
            np.testing.assert_allclose(energy(tail), native_power, rtol=1e-10)
            impulse = shared + tail
            before = round(LATE_START * RATE)
            np.testing.assert_array_equal(impulse[:before], shared[:before])
            result[name] = convolve(source, impulse)
            if name != "native":
                tail.astype("<f4").tofile(output / f"{condition}-{name}.f32")
        by_condition[condition] = result
    blinded = list(by_condition["open"])
    np.random.default_rng(seed).shuffle(blinded)
    mixed = {name: np.concatenate((by_condition["open"][name], np.zeros((RATE, 2)), by_condition["sealed"][name]))
             for name in blinded}
    peak = max(float(np.abs(resample_poly(audio, 4, 1, axis=0)).max()) for audio in mixed.values())
    labels = {"native": "现版 OpenAL EFX", "oracle_controls": "高采样参考控制点 + 同一软件合成",
              "learned": "纯 Java 小 MLP 预估的控制点 + 同一软件合成"}
    for label, name in zip("ABC", blinded, strict=True):
        write_pcm24(output / f"{label}.wav", .84 / peak * mixed[name])
    (output / "答案.txt").write_text(
        "\n".join(f"{label}  {labels[name]}" for label, name in zip("ABC", blinded, strict=True)) + "\n",
        encoding="utf-8",
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dataset", type=Path)
    parser.add_argument("listening_raw", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--shuffle-seed", type=int, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    examples = read_examples(args.dataset, args.listening_raw)
    splits = {split: [row for row in examples if row["split"] == split]
              for split in ("train", "validation", "test", "listening")}
    score, hidden, penalty, model = select_model(splits["train"], splits["validation"])
    with (args.output / "model.bin").open("wb") as weight_file:
        weight_file.write(struct.pack("<3i", len(model[0]), hidden, len(model[-1])))
        for layer in model:
            weight_file.write(layer.tobytes())
    check = np.array([x["x"] for x in splits["listening"]], dtype="<f4")
    np.column_stack((check, predict(check, model))).astype("<f4").tofile(args.output / "crosscheck.f32")
    audio_pack(splits["listening"], args.listening_raw, args.output, model, args.shuffle_seed)
    report = {
        "example_counts": {name: len(examples) for name, examples in splits.items()},
        "model": {"inputs": len(model[0]), "width": hidden, "outputs": len(model[-1]),
                  "validation_score": score, "loss_penalty": penalty},
        "test": metrics(splits["test"], model),
        "listening": metrics(splits["listening"], model),
    }
    (args.output / "测量.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(json.dumps({"counts": report["example_counts"], "model": report["model"],
                      "test": report["test"]["aggregate"], "listening": report["listening"]["aggregate"]},
                     indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
