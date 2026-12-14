"""Compare the shipped Android graph and tile layout with direct convolution of the upstream Torch weights."""
import json
import sys
from pathlib import Path

import numpy as np
import tensorflow as tf

layers = json.loads(Path(sys.argv[1]).read_bytes())
runner = tf.lite.Interpreter(model_path=sys.argv[2], num_threads=1)
runner.allocate_tensors()
input_info, = runner.get_input_details()
output_info, = runner.get_output_details()
assert tuple(input_info["shape"]) == (1, 110, 110, 3)
assert tuple(output_info["shape"]) == (1, 192, 192, 3)


def reference(image):
    feature = np.pad(image, ((7, 7), (7, 7), (0, 0)), mode="edge")
    for layer in layers[:-1]:
        kernel = np.array(layer["weight"], dtype=np.float32)
        windows = np.lib.stride_tricks.sliding_window_view(feature, (3, 3), axis=(0, 1))
        height, width = windows.shape[:2]
        feature = windows.reshape(height * width, -1) @ kernel.reshape(kernel.shape[0], -1).T
        feature = feature.reshape(height, width, -1) + np.array(layer["bias"], dtype=np.float32)
        feature = np.maximum(feature, feature * 0.1)
    kernel = np.array(layers[-1]["weight"], dtype=np.float32)
    height, width = feature.shape[:2]
    full = np.zeros((height * 2 + 2, width * 2 + 2, 3), dtype=np.float32)
    for y in range(4):
        for x in range(4):
            full[y:y + height * 2:2, x:x + width * 2:2] += feature @ kernel[:, :, y, x]
    return np.clip(full[3:-3, 3:-3] + np.array(layers[-1]["bias"], np.float32), 0, 1)


def tiled(image):
    height, width = image.shape[:2]
    result = np.empty((height * 2, width * 2, 3), dtype=np.float32)
    for y in range(0, height, 96):
        for x in range(0, width, 96):
            rows = np.clip(np.arange(y - 7, y + 103), 0, height - 1)
            cols = np.clip(np.arange(x - 7, x + 103), 0, width - 1)
            runner.set_tensor(input_info["index"], image[rows[:, None], cols][None])
            runner.invoke()
            crop = result[y * 2:y * 2 + 192, x * 2:x * 2 + 192]
            crop[:] = runner.get_tensor(output_info["index"])[0, :crop.shape[0], :crop.shape[1]]
    return result


for height, width in [(1, 1), (17, 31), (101, 127)]:
    image = np.random.default_rng(42).random((height, width, 3), dtype=np.float32)
    actual, expected = tiled(image), reference(image)
    np.testing.assert_allclose(actual, expected, rtol=0, atol=0.1 / 255)
    print(f"{width}x{height} -> {2*width}x{2*height}, max channel error {np.max(abs(actual-expected)) * 255:.5f}/255")
