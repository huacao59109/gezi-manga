"""Convert and check the two 2x NCNN graphs from nihui/realcugan-ncnn-vulkan
395302c5c70f1bff604c974e92e0a87e45c9f9ee. Run with TensorFlow 2.20 and
the ncnn Python package: python convert.py UPSTREAM_MODELS OUTPUT_DIRECTORY.
"""
import argparse
import hashlib
import io
from pathlib import Path

import ncnn
import numpy as np
import tensorflow as tf


MODELS = [
    ("models-se/up2x-conservative", "se-conservative", "91c72c136e7ff8556323d4449c5ceeff22d9829bf8463a01137cadb8d59b84a0"),
    ("models-pro/up2x-denoise3x", "pro-denoise3", "815fe3bf3f14f010f4f7a26ab6d2c47330d80c789720639088ccfaf013cec651"),
]
CORE = 128
INPUT = CORE + 36


def read_layers(graph, weights):
    stream = io.BytesIO(weights)
    layers = []
    for row in graph.splitlines()[2:]:
        kind, name, ni, no, *fields = row.split()
        ni, no = int(ni), int(no)
        src, dst = fields[:ni], fields[ni:ni + no]
        params = dict(f.split("=") for f in fields[ni + no:])
        kernel = bias = None
        if kind in {"Convolution", "Deconvolution", "InnerProduct"}:
            count = int(params["2" if kind == "InnerProduct" else "6"])
            channels = int(params["0"])
            assert stream.read(4) == bytes.fromhex("476b3001"), name
            raw = np.frombuffer(stream.read(count * 2), "<f2").astype(np.float32)
            stream.seek((-stream.tell()) % 4, 1)
            bias = tf.constant(np.frombuffer(stream.read(channels * 4), "<f4"))
            k = 1 if kind == "InnerProduct" else int(params["1"])
            raw = raw.reshape(channels, -1, k, k)
            axes = (2, 3, 0, 1) if kind == "Deconvolution" else (2, 3, 1, 0)
            kernel = tf.constant(raw.transpose(axes))
        layers.append((kind, src, dst, params, kernel, bias))
    assert not stream.read()
    return layers


def make_graph(layers, pro):
    @tf.function(input_signature=[tf.TensorSpec([1, INPUT, INPUT, 3], tf.float32, name="image"),
                                  tf.TensorSpec([1, 1, 1, 385], tf.float32, name="context")])
    def network(image, context):
        blobs = {}
        gates = []
        offset = 0
        shared = context[:, :, :, -1:]
        for kind, src, dst, p, kernel, bias in layers:
            x = blobs[src[0]] if src else image
            if kind == "Input":
                x = image * 0.7 + 0.15 if pro else image
            elif kind in {"Convolution", "Deconvolution", "InnerProduct"}:
                stride = int(p.get("3", 1))
                if kind == "Deconvolution":
                    n = (x.shape[1] - 1) * stride + kernel.shape[0]
                    x = tf.nn.conv2d_transpose(x, kernel, [1, n, n, bias.shape[0]], stride, "VALID")
                    pad = int(p.get("4", 0))
                    if pad:
                        x = x[:, pad:-pad, pad:-pad, :]
                else:
                    x = tf.nn.conv2d(x, kernel, stride, "VALID")
                x = x + bias
                act = int(p.get("9", 0))
                if act == 1:
                    x = tf.nn.relu(x)
                elif act == 2:
                    x = tf.nn.leaky_relu(x, alpha=0.1)
                elif act == 4:
                    local = tf.sigmoid(x)
                    end = offset + local.shape[-1]
                    x = local * (1 - shared) + context[:, :, :, offset:end] * shared
                    gates.append(x)
                    offset = end
                else:
                    assert act == 0
            elif kind == "Pooling":
                x = tf.reduce_mean(x, (1, 2), keepdims=True)
            elif kind == "Crop":
                pad = int(p["-23309"].split(",")[1])
                x = x[:, pad:-pad, pad:-pad, :]
            elif kind == "BinaryOp":
                y = blobs[src[1]]
                x = x * y if p.get("0") == "2" else x + y
            else:
                assert kind == "Split"
            for name in dst:
                blobs[name] = x
        x = blobs["out0"]
        assert x.shape[1:] == (CORE * 2, CORE * 2, 3) and offset == 384
        return tf.clip_by_value((x - 0.15) / 0.7 if pro else x, 0, 1), tf.concat(gates, axis=-1)
    return network


def check(model, base, pro):
    runtime = tf.lite.Interpreter(model_content=model, num_threads=3)
    runtime.allocate_tensors()
    inputs, outputs = runtime.get_input_details(), runtime.get_output_details()
    assert [tuple(i["shape"][1:]) for i in inputs] == [(INPUT, INPUT, 3), (1, 1, 385)]
    assert [tuple(o["shape"][1:]) for o in outputs] == [(CORE*2, CORE*2, 3), (1, 1, 384)]
    image = np.random.default_rng(427).random((1, INPUT, INPUT, 3), dtype=np.float32)
    context = np.zeros((1, 1, 1, 385), np.float32)
    runtime.set_tensor(inputs[0]["index"], image)
    runtime.set_tensor(inputs[1]["index"], context)
    runtime.invoke()
    result = runtime.get_tensor(outputs[0]["index"])
    context[..., :-1] = runtime.get_tensor(outputs[1]["index"])
    context[..., -1] = 1
    runtime.set_tensor(inputs[1]["index"], context)
    runtime.invoke()
    np.testing.assert_allclose(result, runtime.get_tensor(outputs[0]["index"]), atol=0.0002)
    net = ncnn.Net()
    net.opt.num_threads = 3
    net.opt.use_packing_layout = False
    assert net.load_param(str(base.with_suffix(".param"))) == net.load_model(str(base.with_suffix(".bin"))) == 0
    ex = net.create_extractor()
    raw = image[0] * 0.7 + 0.15 if pro else image[0]
    planar = raw.transpose(2, 0, 1).copy()
    assert ex.input("in0", ncnn.Mat(planar).clone()) == 0
    status, mat = ex.extract("out0")
    assert status == 0
    ref = np.asarray(mat).transpose(1, 2, 0)
    ref = np.clip((ref - 0.15) / 0.7 if pro else ref, 0, 1)
    np.testing.assert_allclose(result[0], ref, atol=0.001)
    print(base.name, "max RGB error (0..255)", np.max(np.abs(ref - result[0])) * 255, flush=True)

    # Check the reader's reflect padding, shared attention, edge tiles and 2x placement
    # against one untiled NCNN pass with the same attention vectors.
    h, w = 179, 303
    y, x = np.indices((h, w))
    pattern = np.stack(((x // 2 + y // 3) % 2, (x % 35) / 35, (y % 61) / 61), axis=-1).astype(np.float32)
    padded = np.pad(pattern, ((18, CORE + 18), (18, CORE + 18), (0, 0)), mode="reflect")
    stitched = np.empty((2*h, 2*w, 3), dtype=np.float32)
    tiles = [(i, j) for i in range(0, h, CORE) for j in range(0, w, CORE)]
    context.fill(0)
    # Box average all source pixels into the same thumbnail cells used by the Android reader.
    cells = ((y * CORE // h) * CORE + x * CORE // w).ravel()
    counts = np.bincount(cells)
    small = np.stack([np.bincount(cells, weights=np.rint(255 * pattern[..., c]).ravel())
                      for c in range(3)], axis=-1)
    small = ((small + counts[:, None] // 2) // counts[:, None]).reshape(CORE, CORE, 3).astype(np.float32) / 255
    overview = np.pad(small, ((18, 18), (18, 18), (0, 0)), mode="reflect")
    runtime.set_tensor(inputs[0]["index"], overview[None])
    runtime.set_tensor(inputs[1]["index"], context)
    runtime.invoke()
    context[..., :-1] = runtime.get_tensor(outputs[1]["index"])
    context[..., -1] = 1
    for i, j in tiles:
        runtime.set_tensor(inputs[0]["index"], padded[None, i:i+INPUT, j:j+INPUT])
        runtime.set_tensor(inputs[1]["index"], context)
        runtime.invoke()
        dest = stitched[2*i:2*(i+CORE), 2*j:2*(j+CORE)]
        dest[:] = runtime.get_tensor(outputs[0]["index"])[0, :dest.shape[0], :dest.shape[1]]
    full = padded[:h + 36 + h % 2, :w + 36 + w % 2]
    raw = full * 0.7 + 0.15 if pro else full
    ex = net.create_extractor()
    planar = raw.transpose(2, 0, 1).copy()
    assert ex.input("in0", ncnn.Mat(planar).clone()) == 0
    gate_names = [s.split()[5] for s in base.with_suffix(".param").read_text().splitlines() if "convsigmoid_" in s]
    offset = 0
    for name, count in zip(gate_names, (64, 128, 128, 64), strict=True):
        gate = context.ravel()[offset:offset+count]
        assert ex.input(name, ncnn.Mat(gate).clone()) == 0
        offset += count
    status, mat = ex.extract("out0")
    assert status == 0
    ref = np.asarray(mat).transpose(1, 2, 0)[:2*h, :2*w]
    ref = np.clip((ref - 0.15) / 0.7 if pro else ref, 0, 1)
    np.testing.assert_allclose(stitched, ref, atol=0.001)
    print(base.name, "tiled vs full-frame fixed gates, max RGB error (0..255)",
          np.max(np.abs(stitched - ref)) * 255, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("upstream_models", type=Path)
    parser.add_argument("out", type=Path)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    for source, name, digest in MODELS:
        base = args.upstream_models / source
        weights = base.with_suffix(".bin").read_bytes()
        assert hashlib.sha256(weights).hexdigest() == digest
        pro = name.startswith("pro-")
        network = make_graph(read_layers(base.with_suffix(".param").read_text(), weights), pro)
        model = tf.lite.TFLiteConverter.from_concrete_functions([network.get_concrete_function()]).convert()
        check(model, base, pro)
        (args.out / (name + ".tflite")).write_bytes(model)
