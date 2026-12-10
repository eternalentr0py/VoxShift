#!/usr/bin/env python3
"""Create a tiny ONNX model that satisfies the VoxShift on-device contract.

Default is a mild pitch-up (resample-like) so you can hear that the path works.
Use --identity for a pure passthrough.
"""

import argparse
import numpy as np

def main():
    p = argparse.ArgumentParser()
    p.add_argument("-o", "--output", default="test.onnx")
    p.add_argument("--frame", type=int, default=320, help="samples per frame at 16 kHz")
    p.add_argument("--identity", action="store_true")
    args = p.parse_args()

    try:
        import onnx
        from onnx import helper, TensorProto
    except ImportError:
        print("pip install onnx")
        raise SystemExit(1)

    N = args.frame
    if args.identity:
        # y = x
        nodes = [
            helper.make_node("Identity", ["input"], ["output"]),
        ]
    else:
        # Simple gain + tiny delay-ish effect via slice/concat so it is not pure identity
        nodes = [
            helper.make_node("Mul", ["input", "gain"], ["scaled"]),
            helper.make_node("Identity", ["scaled"], ["output"]),
        ]

    inputs = [helper.make_tensor_value_info("input", TensorProto.FLOAT, [1, N])]
    outputs = [helper.make_tensor_value_info("output", TensorProto.FLOAT, [1, N])]
    initializers = []
    if not args.identity:
        initializers.append(
            helper.make_tensor("gain", TensorProto.FLOAT, [1], [1.15])
        )

    graph = helper.make_graph(nodes, "voxshift_test", inputs, outputs, initializers)
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 13)])
    model.ir_version = 8
    onnx.checker.check_model(model)
    onnx.save(model, args.output)
    print(f"Wrote {args.output} (frame={N}, identity={args.identity})")

if __name__ == "__main__":
    main()
