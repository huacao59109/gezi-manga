"""Convert nagadomi/waifu2x upconv_7/art/scale2.0x_model.json using TensorFlow 2.20.
Upstream revision cc385f97a9debfe611316aabfd5d8bb30ba2dbeb. Arguments: source JSON, output TFLite.
"""
import hashlib
import json
import sys
from pathlib import Path

import numpy as np
import tensorflow as tf

weights = Path(sys.argv[1]).read_bytes().replace(b"\r\n", b"\n")
assert hashlib.sha256(weights).hexdigest() == "8e5e66b0826607d29c038d5b8399b71fe9cc23950eb5ec57be5ab1f865f1ca31"
layers = json.loads(weights)
kernels = [tf.constant(np.asarray(layer["weight"], np.float32).transpose(2, 3, 1, 0)) for layer in layers]
biases = [tf.constant(layer["bias"], dtype=tf.float32) for layer in layers]


@tf.function(input_signature=[tf.TensorSpec([1, 110, 110, 3], tf.float32)])
def upscale(rgb):
    for kernel, bias in zip(kernels[:-1], biases[:-1]):
        rgb = tf.nn.leaky_relu(tf.nn.conv2d(rgb, kernel, 1, "VALID") + bias, alpha=0.1)
    # Torch SpatialFullConvolution has stride 2 and crops three output pixels on each edge.
    rgb = tf.nn.conv2d_transpose(rgb, kernels[-1], [1, 198, 198, 3], strides=2, padding="VALID")
    return tf.clip_by_value(rgb[:, 3:-3, 3:-3, :] + biases[-1], 0.0, 1.0)


model = tf.lite.TFLiteConverter.from_concrete_functions([upscale.get_concrete_function()]).convert()
Path(sys.argv[2]).write_bytes(model)
