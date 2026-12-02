"""Export the contributed Blockbench devices and their in-game states. Requires Pillow."""

import base64
from copy import deepcopy
from io import BytesIO
import json
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "design/artist-models"
MOD_ID = "net_music_can_play_bili"
ASSETS = ROOT / "src/main/resources/assets" / MOD_ID
ARTIST = "很可能是会说话的狗"
HELD_BEZEL_INSET = 0.25


def write_json(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False, allow_nan=False) + "\n", encoding="utf-8")


def project(name):
    return json.loads((SOURCE / (name + ".bbmodel")).read_text(encoding="utf-8"))


def texture(doc, index=0):
    source = doc["textures"][index]["source"]
    return Image.open(BytesIO(base64.b64decode(source.split(",", 1)[1]))).convert("RGBA")


def save_texture(kind, name, image):
    directory = ASSETS / "textures" / kind / "devices"
    directory.mkdir(parents=True, exist_ok=True)
    image.save(directory / (name + ".png"))
    return f"{MOD_ID}:{kind}/devices/{name}"


def cube(doc, element, texture_key="#art"):
    size = doc["resolution"]
    inflate = element.get("inflate", 0)
    result = {
        "from": [round(v - inflate, 6) for v in element["from"]],
        "to": [round(v + inflate, 6) for v in element["to"]],
        "faces": {},
    }
    if any(element.get("rotation", [])):
        result["rotation"] = dict(zip("xyz", element["rotation"]), origin=element["origin"])
    for side, face in element["faces"].items():
        if face.get("texture") is None:
            continue
        uv = [round(v * 16 / size[dim], 7) for v, dim in zip(face["uv"], ("width", "height") * 2)]
        out = {"uv": uv, "texture": texture_key}
        if face.get("rotation"):
            out["rotation"] = face["rotation"]
        result["faces"][side] = out
    return result


def move(element, x=0, y=0, z=0):
    out = deepcopy(element)
    for arr in [out["from"], out["to"]] + ([out["rotation"]["origin"]] if "rotation" in out else []):
        for i, value in enumerate((x, y, z)):
            arr[i] = round(arr[i] + value, 6)
    return out


def model(kind, name, art, elements, *, extra=None):
    path = ASSETS / "models" / kind / (name + ".json")
    previous = json.loads(path.read_text(encoding="utf-8-sig")) if path.exists() else {}
    data = {"credit": ARTIST, "textures": {"particle": "#art", "art": art, **(extra or {})}, "elements": elements}
    if kind == "block":
        data["parent"] = "minecraft:block/block"
    if display := previous.get("display"):
        data["display"] = display
    write_json(path, data)


def alternate(name, parent, art):
    write_json(ASSETS / "models/block" / (name + ".json"),
               {"parent": f"{MOD_ID}:block/{parent}", "textures": {"art": art}})


def trim_held_bezel(parts):
    """Cut the outer quarter pixel off an axis-aligned shell, keeping its screen opening and UV grid."""
    for axis in (0, 1):
        low = min(part["from"][axis] for part in parts) + HELD_BEZEL_INSET
        high = max(part["to"][axis] for part in parts) - HELD_BEZEL_INSET
        for part in parts:
            start, end = part["from"][axis], part["to"][axis]
            new_start = min(max(start, low), high)
            new_end = min(max(end, low), high)
            part["from"][axis], part["to"][axis] = new_start, new_end
            if start == end or (start == new_start and end == new_end):
                continue
            cut_start, cut_end = new_start - start, end - new_end
            for side, face in part["faces"].items():
                if (axis == 0 and side in ("east", "west")) or (axis == 1 and side in ("up", "down")):
                    continue
                uv = face["uv"]
                step = (uv[axis + 2] - uv[axis]) / (end - start)
                # North-facing U runs toward -X; the upright faces' V runs toward -Y.
                first, last = (cut_end, cut_start) if side == "north" or axis == 1 else (cut_start, cut_end)
                uv[axis] = round(uv[axis] + first * step, 7)
                uv[axis + 2] = round(uv[axis + 2] - last * step, 7)


def mp4_held_parts(elements):
    """Remove the spare end rows and seat the side controls against the narrower shell."""
    body, *controls = elements
    base, top = body["from"][1], body["to"][1]
    parts = []
    for low, high, shift in ((base, base + 1, 1), (base + 2, top - 2, 0), (top - 1, top, -1)):
        part = deepcopy(body)
        part["from"][1], part["to"][1] = low + shift, high + shift
        if low != base:
            del part["faces"]["down"]
        if high != top:
            del part["faces"]["up"]
        for side in ("north", "south", "east", "west"):
            uv = part["faces"][side]["uv"]
            v_top, v_bottom = uv[1], uv[3]
            v_step = (v_bottom - v_top) / (top - base)
            uv[1] = v_top + (top - high) * v_step
            uv[3] = v_top + (top - low) * v_step
        parts.append(part)
    trim_held_bezel(parts)
    for control in deepcopy(controls):
        control["from"][0] += HELD_BEZEL_INSET
        control["to"][0] -= HELD_BEZEL_INSET
        parts.append(control)
    return parts


def pad_held_parts(elements, image):
    """Open the live screen aperture and fit the brass and side button to its rim."""
    body, trim = deepcopy(elements)
    top = body["to"][1]
    col, row = 16 / image.width, 16 / image.height

    def opaque_uv(uv):
        pixels = [round(v / step) for v, step in zip(uv, (col, row) * 2)]
        visible = image.crop(pixels).getchannel("A").getbbox()
        return [(base + offset) * step for base, offset, step in zip(pixels[:2] * 2, visible, (col, row) * 2)]

    def north_patch(element, uv):
        u0, v0, u1, v1 = element["faces"]["north"]["uv"]
        x0, y0, z = element["from"]
        x1, y1, _ = element["to"]
        dx, dy = (x1 - x0) / (u1 - u0), (y1 - y0) / (v1 - v0)
        left, upper, right, lower = uv
        return {"from": [round(x1 - (right - u0) * dx, 6), round(y1 - (lower - v0) * dy, 6), z],
                "to": [round(x1 - (left - u0) * dx, 6), round(y1 - (upper - v0) * dy, 6), z],
                "faces": {"north": {**element["faces"]["north"], "uv": uv}}}

    x_min, x_max = trim["from"][0], trim["to"][0]
    uv = trim["faces"]["up"]["uv"]
    left, _, right, _ = opaque_uv(uv)
    strip_min, strip_max = [round(x_min + (edge - uv[0]) * (x_max - x_min) / (uv[2] - uv[0]), 6)
                            for edge in (left, right)]

    def face_between(element, side, start, end):
        face = deepcopy(element["faces"][side])
        u0, v0, u1, v1 = face["uv"]
        x0, x1 = element["from"][0], element["to"][0]
        if side == "north":
            start, end = x0 + x1 - end, x0 + x1 - start
        step = (u1 - u0) / (x1 - x0)
        face["uv"] = [round(u0 + (start - x0) * step, 6), v0, round(u0 + (end - x0) * step, 6), v1]
        return face

    # Three adjacent top faces meet at the same height without overlapping.
    covers = []
    for start, end in ((body["from"][0], strip_min), (strip_max, body["to"][0])):
        covers.append({"from": [start, top, body["from"][2]], "to": [end, top, body["to"][2]],
                       "faces": {"up": face_between(body, "up", start, end)}})
    del body["faces"]["up"]
    faces = {side: face_between(trim, side, strip_min, strip_max) for side in ("up", "north", "south")}
    for side in ("north", "south"):
        faces[side]["uv"][3] = faces[side]["uv"][1] + row
    brass = {"from": [strip_min, top - 1, trim["from"][2]], "to": [strip_max, top, trim["to"][2]], "faces": faces}

    u0, v0, u1, v1 = trim["faces"]["north"]["uv"]
    button = north_patch(trim, opaque_uv([u0, v0 + row, u1, v1]))
    # The former 11×6 screen fit was scaled uniformly to 13 columns. Keep the key's
    # displayed size and position when the housing is now fitted to all eight rows.
    center_y = (body["from"][1] + top) / 2
    for corner in (button["from"], button["to"]):
        corner[1] = round(center_y + (corner[1] - center_y) * (8 * 11) / (6 * 13), 6)
    u0, v0, u1, v1 = body["faces"]["north"]["uv"]
    rim = [north_patch(body, bounds) for bounds in (
        [u0, v0, u1, v0 + row], [u0, v1 - row, u1, v1],
        [u0, v0 + row, u0 + col, v1 - row], [u1 - col, v0 + row, u1, v1 - row])]
    del body["faces"]["north"]
    trim_held_bezel([body, brass, *covers, *rim])
    # The button follows the case edge while its inner edge stays clear of the glass.
    button["from"][0] += HELD_BEZEL_INSET
    return [body, brass, button, *covers, *rim]


def handhelds():
    for src, name in [("MP3", "mp4"), ("Pad", "pad"), ("举报器", "media_management_tool"),
                      ("全息眼镜", "holographic_glasses"), ("隐形耳机", "invisible_headphones"),
                      ("猫耳耳机", "invisible_headphones_cat")]:
        doc = project(src)
        elements = [cube(doc, e) for e in doc["elements"]]
        if name == "pad":
            elements = [move(e, y=3) for e in elements]
        image = texture(doc)
        art = save_texture("item", name, image)
        model("item", name, art, elements)
        if name == "pad":
            model("item", "pad_held", art, pad_held_parts(elements, image))
        if name == "mp4":
            model("item", "mp4_held", art, mp4_held_parts(elements))


def receiver():
    doc = project("直播机")
    name = "live_streamer"
    textures = {t["id"]: texture(doc, i) for i, t in enumerate(doc["textures"])}
    off = save_texture("block", name, textures["idle"])
    model("block", name, off, [cube(doc, e) for e in doc["elements"]])
    alternate(name + "_active", name, save_texture("block", name + "_active", textures["active"]))


def speaker():
    doc = project("音响")
    by_id = {e["uuid"]: cube(doc, e) for e in doc["elements"]}
    groups = {g["uuid"]: g["name"] for g in doc["groups"]}
    sections = {}

    def visit(node):
        sections[groups[node["uuid"]]] = [by_id[child] for child in node["children"] if isinstance(child, str)]
        for child in node["children"]:
            if isinstance(child, dict):
                visit(child)

    for node in doc["outliner"]:
        visit(node)
    img = texture(doc)
    art = save_texture("block", "speaker", img)
    model("block", "speaker", art, sections["固定底座"] + sections["水平转架"] + sections["俯仰箱体"])
    for part, group in (("mount", "固定底座"), ("wall_arm", "壁装托臂"), ("yoke", "水平转架"), ("head", "俯仰箱体")):
        model("block", "speaker_" + part, art, sections[group])
    # 高音单元边缘的右下像素作为工作指示灯。
    img.putpixel((35, 15), (255, 175, 79, 255))
    active = save_texture("block", "speaker_active", img)
    alternate("speaker_active", "speaker", active)
    alternate("speaker_head_active", "speaker_head", active)
    variants = {}
    for lit in (False, True):
        variants["activated=" + str(lit).lower()] = {
            "type": f"{MOD_ID}:speaker_mount", "mount": f"{MOD_ID}:block/speaker_mount",
            "wall_arm": f"{MOD_ID}:block/speaker_wall_arm", "yoke": f"{MOD_ID}:block/speaker_yoke",
            "head": f"{MOD_ID}:block/speaker_head" + ("_active" if lit else "")}
    write_json(ASSETS / "blockstates/speaker.json", {"variants": variants})


def console():
    doc = project("中控台")
    art = save_texture("block", "control_console", texture(doc))
    elements = [cube(doc, e) for e in doc["elements"]]
    lower, upper = [], []
    for element in elements:
        lo, hi = element["from"][1], element["to"][1]
        if "rotation" in element or hi <= 16:
            lower.append(element)
            continue
        if lo >= 16:
            upper.append(move(element, y=-16))
            continue
        bottom, top = deepcopy(element), deepcopy(element)
        bottom["to"][1] = top["from"][1] = 16
        del bottom["faces"]["up"], top["faces"]["down"]
        for side in ("north", "south", "east", "west"):
            _, v0, _, v1 = element["faces"][side]["uv"]
            split = round(v0 + (v1 - v0) * (hi - 16) / (hi - lo), 7)
            bottom["faces"][side]["uv"][1] = top["faces"][side]["uv"][3] = split
        lower.append(bottom)
        upper.append(move(top, y=-16))
    for suffix, parts in [("", elements), ("_lower", lower), ("_upper", upper)]:
        model("block", "control_console" + suffix, art, parts)


def turntable():
    doc = project("现代唱片机")
    by_id = {e["uuid"]: e for e in doc["elements"]}
    groups = {g["uuid"]: g["name"] for g in doc["groups"]}
    cabinet, lid = {}, []
    for child in doc["outliner"][0]["children"]:
        if isinstance(child, str):
            element = by_id[child]
            cabinet[element["name"]] = move(cube(doc, element), x=8, z=8)
        else:
            assert groups[child["uuid"]] == "玻璃盖"
            for uid in child["children"]:
                element = by_id[uid]
                # 将玻璃略抬入原有盖框，合盖后给唱臂转轴留出间隙。
                lid.append(move(cube(doc, element), x=8, y=-3.375 if element["name"] == "玻璃" else -4, z=-4))
    art = save_texture("block", "modern_turntable", texture(doc))
    # 固定轴耳夹住后框中线，开盖时玻璃和整圈盖框都绕这条轴转动。
    for x in (2, 12):
        cabinet[f"盖轴耳{x}"] = {"from": [x, 4.75, 14.625], "to": [x + 2, 6.25, 15.375],
                                 "faces": cabinet["唱臂转轴"]["faces"]}
    opened = deepcopy(lid)
    for e in opened:
        e["rotation"] = {"axis": "x", "angle": 40, "origin": [8, 6, 15]}
    model("block", "modern_turntable", art, list(cabinet.values()) + opened)
    playing = deepcopy(cabinet)
    playing["唱臂"]["rotation"] = {"axis": "y", "angle": -35, "origin": [2.5, 4, 12]}
    model("block", "modern_turntable_playing", art, list(playing.values()) + lid)


def export_projector_flipbook(entry):
    name = Path(entry["name"]).stem
    path = ASSETS / "textures/block/redstone_media" / (name + ".png")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(base64.b64decode(entry["source"].split(",", 1)[1]))
    animation = {"frametime": entry["frame_time"], "interpolate": entry["frame_interpolate"]}
    order = entry["frame_order_type"]
    if order == "custom" and entry["frame_order"].strip():
        frames = []
        for token in entry["frame_order"].split():
            index, separator, duration = token.partition(":")
            frames.append({"index": int(index), "time": int(duration)} if separator else int(index))
        animation["frames"] = frames
    elif order in ("backwards", "back_and_forth"):
        frames = list(range(entry["height"] // entry["width"]))
        animation["frames"] = frames[::-1] if order == "backwards" else frames + frames[-2:0:-1]
    metadata = {"animation": animation}
    meta_path = path.with_suffix(".png.mcmeta")
    if not meta_path.exists() or json.loads(meta_path.read_text(encoding="utf-8")) != metadata:
        write_json(meta_path, metadata)
    return f"{MOD_ID}:block/redstone_media/{name}"


def projectors():
    for source, name, effect_name in [("投影仪", "video_projector", "悬浮取景框"),
                                      ("歌词投影仪", "lyric_projector", "悬浮歌词横条")]:
        doc = project(source)
        indices = {t["id"]: i for i, t in enumerate(doc["textures"])}
        active = save_texture("block", name, texture(doc, indices["active"]))
        idle = save_texture("block", name + "_idle", texture(doc, indices["idle"]))
        effect = next(e for e in doc["elements"] if e["name"] == effect_name)
        pieces = {e["name"]: cube(doc, e) for e in doc["elements"] if e is not effect}
        base = [pieces[label] for label in ("前脚", "后脚", "左支臂", "右支臂")]
        swivel = deepcopy(pieces["转轴"])
        swivel.pop("rotation")
        swivel["to"][1] = 3.05
        base.append(swivel)
        # 叉架的两臂在金属框外侧，俯仰时只绕两侧轴销转动。材质取自原底座的对应表面。
        def bracket(template, low, high):
            return {"from": low, "to": high, "faces": deepcopy(pieces[template]["faces"])}
        yoke = [bracket("前脚", [3.5, 3.05, 7.25], [12.5, 3.25, 8.75]),
                bracket("左支臂", [3.5, 3.25, 7.45], [4.375, 7.45, 8.55]),
                bracket("右支臂", [11.625, 3.25, 7.45], [12.5, 7.45, 8.55]),
                bracket("转轴", [4.375, 6.65, 7.6], [4.75, 7.25, 8.4]),
                bracket("转轴", [11.25, 6.65, 7.6], [11.625, 7.25, 8.4])]
        head = [deepcopy(pieces[label]) for label in ("左框", "右框", "前框", "后框", "镜片")]
        # 镜片中心位于 (8, 7, 8)，烘焙时的法线沿 +Y。
        for i, e in enumerate(head):
            e.pop("rotation")
            head[i] = move(e, y=2)
        parked = deepcopy(head)
        for e in parked:
            e["rotation"] = {"axis": "x", "angle": -22.5, "origin": [8, 7, 8]}
        model("block", name, idle, base + yoke + parked)
        model("block", name + "_base", idle, base)
        model("block", name + "_yoke", idle, yoke)
        model("block", name + "_head", idle, head)
        # 把美术稿中倾斜的光片转入镜头局部坐标，在玻璃前留出两个模型像素。
        decal = cube(doc, effect, "#pattern")
        decal.pop("rotation")
        x, y, z = effect["origin"]
        decal = move(decal, x=8 - x, y=9 - y, z=8 - z)
        decal.update(shade=effect["shade"], light_emission=effect["light_emission"])
        if name == "video_projector":
            decal["rotation"] = {"axis": "y", "angle": -45, "origin": [8, 9, 8]}
        model("block", name + "_activated", active, head + [decal],
              extra={"pattern": export_projector_flipbook(doc["textures"][indices["pattern"]])})
        write_json(ASSETS / "blockstates" / (name + ".json"),
                   {"variants": {"": {"model": f"{MOD_ID}:block/{name}_base"}}})


if __name__ == "__main__":
    handhelds()
    receiver()
    speaker()
    console()
    turntable()
    projectors()
