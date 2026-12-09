#!/usr/bin/env python3
"""将 RoomListeningFixtureTest 导出的脉冲数据制作成等尾音能量的盲听 WAV。"""

import argparse
import csv
import json
import wave
from pathlib import Path

import numpy as np
from scipy.ndimage import gaussian_filter1d
from scipy.optimize import least_squares, nnls
from scipy.signal import butter, fftconvolve, resample_poly, sosfilt


RATE = 48_000
LATE_START = .055
LATE_RAMP = .020
SCENE_SECONDS = 6


def open_pcm(path):
    pcm = np.fromfile(path, dtype="<f4").astype(np.float64)
    if pcm.size == 0 or pcm.size % 2 or not np.isfinite(pcm).all():
        raise ValueError(f"无效的双声道回环数据 {path}")
    return pcm.reshape(-1, 2)


def fade_in(time, onset, length):
    progress = np.clip((time - onset) / length, 0, 1)
    return .5 - .5 * np.cos(np.pi * progress)


def decay_db(energy):
    integrated = np.cumsum(energy[::-1], axis=0)[::-1]
    return 10 * np.log10(np.maximum(1e-12, integrated / max(integrated[0], 1e-12)))


def get_reference(path):
    rows = np.loadtxt(path, skiprows=1, delimiter=",")
    first = gaussian_filter1d(rows[:, 1:7].reshape(-1, 2, 3), .85, axis=0, mode="constant")
    second = gaussian_filter1d(rows[:, 7:13].reshape(-1, 2, 3), .85, axis=0, mode="constant")
    return rows[:, 0], first, second


def fit_decay(time, energy, gate, modes):
    """对批次 A 拟合可并行实现的指数能量包络，左右声道共用衰减率。"""
    result = np.zeros_like(energy)
    params = []
    late_time = np.maximum(0, time - LATE_START)
    for band in range(energy.shape[-1]):
        channel_energy = energy[:, :, band]
        total = channel_energy.sum(axis=1) * gate**2
        valid = (time >= LATE_START + LATE_RAMP) & (decay_db(total) >= -43)
        if np.count_nonzero(valid) < 6:
            raise ValueError("可用于衰减拟合的时间格不足")

        def templates(rates):
            return np.exp(-np.log(1e6) * late_time[:, None] / rates)

        def weighted_curves(rates):
            atoms = templates(rates) * gate[:, None] ** 2
            return atoms, np.cumsum(atoms[::-1], axis=0)[::-1]

        target = np.cumsum(total[::-1])[::-1]
        # 拟合实际能量衰减曲线，用目标能量缩放误差，减少响的初期掩盖较弱的后段。
        scale = np.maximum(target[valid], total.sum() * 1e-4)

        def loss(rates):
            _, curves = weighted_curves(rates)
            weights, _ = nnls(curves[valid] / scale[:, None], target[valid] / scale)
            estimate = curves @ weights
            return np.log10(np.maximum(estimate[valid], 1e-20) / target[valid])

        guesses = [[.18], [.50], [1.4], [2.8]] if modes == 1 else [
            [.16, .7], [.28, 1.3], [.5, 2], [1, 3.5], [.18, 3.5]
        ]
        best = min(
            (least_squares(loss, guess, bounds=(.075, 5), max_nfev=160) for guess in guesses),
            key=lambda fit: fit.cost,
        )
        rates = np.sort(best.x)
        _, curves = weighted_curves(rates)
        channels = []
        for side in range(2):
            target_side = np.cumsum((channel_energy[:, side] * gate**2)[::-1])[::-1]
            weights, _ = nnls(curves[valid] / scale[:, None], target_side[valid] / scale)
            result[:, side, band] = templates(rates) @ weights
            channels.append(weights.tolist())
        params.append({"rt60_seconds": rates.tolist(), "channel_mode_weights": channels})
    return result, params


def mean_decay_error(time, goal, estimate, gate):
    errors = []
    for band in range(goal.shape[-1]):
        actual = decay_db(goal[:, :, band].sum(axis=1) * gate**2)
        predicted = decay_db(estimate[:, :, band].sum(axis=1) * gate**2)
        valid = (time >= LATE_START + LATE_RAMP) & (actual >= -40)
        errors.append(float(np.sqrt(np.mean((actual[valid] - predicted[valid]) ** 2))))
    return errors


def noise_bands(samples):
    """参考与简化用同一份连续分频噪声，随机尾音纹理不成为提示。"""
    rng = np.random.default_rng(538177)
    noise = rng.normal(size=(samples + 2400, 2))
    shapes = [("lowpass", 300), ("bandpass", (300, 1500)), ("highpass", 1500)]
    output = []
    for kind, cutoff in shapes:
        filt = butter(4, cutoff, kind, fs=RATE, output="sos")
        band = sosfilt(filt, noise, axis=0)[2400:]
        output.append(band / np.sqrt(np.mean(band**2, axis=0)))
    return np.stack(output, axis=-1)


def synthesize_ir(times, energies, noise):
    sample_positions = np.arange(noise.shape[0]) / RATE
    wet = np.zeros(noise.shape[:2])
    for side in range(2):
        for band in range(3):
            strength = np.interp(sample_positions, times, energies[:, side, band], left=0, right=0)
            wet[:, side] += noise[:, side, band] * np.sqrt(np.maximum(0, strength))
    return wet


def energy(pcm):
    return float(np.sum(np.square(pcm)))


def add_impulse_source():
    """构造有静音间隔的宽带击打与短音符，供三版复用。"""
    rng = np.random.default_rng(6301)
    source = np.zeros(RATE * SCENE_SECONDS)
    for at, level in ((.4, .80), (1.15, .63), (4.12, .68)):
        time = np.arange(round(.085 * RATE)) / RATE
        noise = sosfilt(butter(2, (180, 6700), "bandpass", fs=RATE, output="sos"),
                        rng.uniform(-1, 1, size=time.size))
        signal = noise * np.exp(-time / .010) + .35 * np.sin(2 * np.pi * 190 * time) * np.exp(-time / .023)
        start = round(at * RATE)
        source[start:start + len(time)] += level * signal
    for at, frequency, level in ((2.02, 261.63, .35), (2.24, 329.63, .29), (2.48, 392.00, .26),
                                 (2.72, 523.25, .24), (2.72, 196.00, .18)):
        time = np.arange(round(.46 * RATE)) / RATE
        tones = (
            np.sin(2 * np.pi * frequency * time) * np.exp(-time / .10)
            + .3 * np.sin(2 * np.pi * 2.01 * frequency * time) * np.exp(-time / .052)
            + .2 * np.sin(2 * np.pi * 3.97 * frequency * time) * np.exp(-time / .025)
        )
        envelope = fade_in(time, 0, .002) * (1 - fade_in(time, .40, .06))
        start = round(at * RATE)
        source[start:start + len(time)] += level * envelope * tones
    return source


def convolve(source, impulse):
    return np.column_stack([fftconvolve(source, impulse[:, side])[:source.size] for side in range(2)])


def render_scene(raw, condition, shared, source):
    times, batch_a, batch_b = get_reference(raw / f"{condition}-reference.csv")
    bin_gate = fade_in(times, LATE_START, LATE_RAMP)
    compact, params = fit_decay(times, batch_a, bin_gate, 2)
    single, _ = fit_decay(times, batch_a, bin_gate, 1)
    efx = open_pcm(raw / f"{condition}-efx.f32")
    assert shared.shape == efx.shape
    noise = noise_bands(efx.shape[0])
    wet_gate = fade_in(np.arange(efx.shape[0]) / RATE, LATE_START, LATE_RAMP)[:, None]
    tails = {
        "native": efx * wet_gate,
        "reference": synthesize_ir(times, (batch_a + batch_b) / 2, noise) * wet_gate,
        "compact": synthesize_ir(times, compact, noise) * wet_gate,
    }
    native_energy = energy(tails["native"])
    if native_energy <= 1e-9:
        raise ValueError(f"{condition} 的生产尾音能量缺失")
    shared_energy = energy(shared)
    before = np.arange(shared.shape[0]) / RATE <= LATE_START
    output = {}
    for variant, tail in tails.items():
        matched = tail * np.sqrt(native_energy / energy(tail))
        np.testing.assert_allclose(energy(matched), native_energy, rtol=1e-10)
        impulse = shared + matched
        np.testing.assert_array_equal(impulse[before], shared[before])
        output[variant] = convolve(source, impulse)
    metrics = {
        "reference_batch_disagreement_db_rmse": mean_decay_error(times, batch_b, batch_a, bin_gate),
        "single_decay_db_rmse_on_batch_b": mean_decay_error(times, batch_b, single, bin_gate),
        "two_decay_db_rmse_on_batch_b": mean_decay_error(times, batch_b, compact, bin_gate),
        "two_decay_fit_parameters": params,
        "late_to_shared_impulse_energy_db": 10 * np.log10(native_energy / shared_energy),
    }
    return output, metrics


def write_pcm24(path, stereo):
    values = np.rint(np.clip(stereo, -1, 1) * 8_388_607).astype("<i4")
    with wave.open(str(path), "wb") as wav:
        wav.setparams((2, 3, RATE, len(values), "NONE", "not compressed"))
        wav.writeframes(values.view(np.uint8).reshape(-1, 4)[:, :3].tobytes())


def render(raw, destination, shuffle_seed):
    destination.mkdir(parents=True, exist_ok=True)
    common = open_pcm(raw / "common.f32")
    source = add_impulse_source()
    opened, open_metrics = render_scene(raw, "open", common, source)
    sealed, sealed_metrics = render_scene(raw, "sealed", common, source)
    variant_names = list(opened)
    np.random.default_rng(shuffle_seed).shuffle(variant_names)
    mixed = {name: np.concatenate((opened[name], np.zeros((RATE, 2)), sealed[name])) for name in variant_names}
    true_peak = max(float(np.abs(resample_poly(samples, 4, 1, axis=0)).max()) for samples in mixed.values())
    gain = .84 / true_peak
    for label, name in zip("ABC", variant_names, strict=True):
        write_pcm24(destination / f"{label}.wav", gain * mixed[name])
    names = {"native": "现版 OpenAL EFX", "reference": "高采样离线几何声学参考", "compact": "每频带两组衰减的简化原型"}
    key = "\n".join(f"{label}  {names[name]}" for label, name in zip("ABC", variant_names, strict=True))
    (destination / "答案.txt").write_text(key + "\n", encoding="utf-8")
    listen = (
        "前 6 秒为走廊与大厅连通，后 6 秒为洞口封闭，中间留 1 秒静音。\n"
        "用固定音量试听三版。直达声和早期反射完全相同，同一门洞状态内的三版尾音总能量也一致。\n"
        "重点听击打之后的尾音、大厅开口的方向感、音符停止后是否仍能听出相邻空间。\n"
        "先记下哪版自然、哪版只是听起来更长，以及哪两版难以区分，再打开答案。\n"
    )
    (destination / "听法.txt").write_text(listen, encoding="utf-8")
    with (raw / "scene.csv").open(encoding="utf-8") as source_metadata:
        scene = list(csv.DictReader(source_metadata))
    metrics = {"open": open_metrics, "sealed": sealed_metrics, "scene": scene, "shared_output_gain": gain}
    (destination / "测量.json").write_text(json.dumps(metrics, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("raw", type=Path)
    parser.add_argument("destination", type=Path)
    parser.add_argument("--shuffle-seed", type=int, required=True)
    args = parser.parse_args()
    render(args.raw, args.destination, args.shuffle_seed)


if __name__ == "__main__":
    main()
