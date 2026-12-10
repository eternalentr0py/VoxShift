#!/usr/bin/env python3
"""Writes a tiny streaming ONNX model + config that follows the VoxShift on-device contract.

It is NOT a voice model: it halves the volume and passes a state tensor through unchanged. Use it
to check the on-device path (file picking, ONNX Runtime, state feedback, pitch input) before you
try a real model.

    pip install onnx onnxruntime numpy
    python tools/make_test_model.py            # writes test_gain.onnx and test_gain.json
"""
import json
import sys

import numpy as np
import onnx
from onnx import TensorProto, helper

CHUNK = 640
RATE = 16000
STATE = 8


def build(path="test_gain.onnx"):
    audio = helper.make_tensor_value_info("audio", TensorProto.FLOAT, [1, CHUNK])
    state_in = helper.make_tensor_value_info("state_in", TensorProto.FLOAT, [1, STATE])
    pitch = helper.make_tensor_value_info("pitch", TensorProto.FLOAT, [1])
    out = helper.make_tensor_value_info("audio_out", TensorProto.FLOAT, [1, CHUNK])
    state_out = helper.make_tensor_value_info("state_out", TensorProto.FLOAT, [1, STATE])
    half = helper.make_tensor("half", TensorProto.FLOAT, [1], [0.5])
    nodes = [
        helper.make_node("Mul", ["audio", "half"], ["scaled"]),
        # consume the pitch input so it is a real, used input
        helper.make_node("Mul", ["pitch", "zero"], ["pitch_zero"]),
        helper.make_node("Add", ["scaled", "pitch_zero"], ["audio_out"]),
        helper.make_node("Identity", ["state_in"], ["state_out"]),
    ]
    zero = helper.make_tensor("zero", TensorProto.FLOAT, [1], [0.0])
    graph = helper.make_graph(nodes, "voxshift_test_gain", [audio, state_in, pitch], [out, state_out],
                              initializer=[half, zero])
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 13)])
    model.ir_version = 8
    onnx.checker.check_model(model)
    onnx.save(model, path)


def main():
    build("test_gain.onnx")
    cfg = {
        "sample_rate": RATE,
        "chunk": CHUNK,
        "input": "audio",
        "output": "audio_out",
        "pitch_input": "pitch",
        "states": [{"in": "state_in", "out": "state_out", "shape": [1, STATE]}],
    }
    with open("test_gain.json", "w") as f:
        json.dump(cfg, f, indent=2)

    import onnxruntime as ort
    sess = ort.InferenceSession("test_gain.onnx", providers=["CPUExecutionProvider"])
    x = np.random.randn(1, CHUNK).astype(np.float32) * 0.1
    st = np.ones((1, STATE), dtype=np.float32)
    y, st2 = sess.run(["audio_out", "state_out"], {"audio": x, "state_in": st, "pitch": np.array([-5], dtype=np.float32)})
    assert np.allclose(y, x * 0.5, atol=1e-6) and np.allclose(st2, st)
    print("wrote test_gain.onnx and test_gain.json - self-check passed")


if __name__ == "__main__":
    sys.exit(main())
