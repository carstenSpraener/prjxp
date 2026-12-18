#!/usr/bin/env python3
"""Bakes the pinned model snapshots for prjxp-embed into the build context.

Run at image build time only. The final image contains the weights, so a
container started from GHCR never contacts Hugging Face.
"""

import os
import sys

from huggingface_hub import snapshot_download

COMMON = [
    "config.json",
    "modules.json",
    "1_Pooling/config.json",
    "tokenizer.json",
    "tokenizer_config.json",
    "special_tokens_map.json",
    "README.md",
    "LICENSE*",
]

MODELS = [
    {
        # bge-m3 only publishes PyTorch weights (no safetensors). TEI/Candle can
        # load pytorch_model.bin, but that spikes RAM during startup, so the
        # builder converts it to model.safetensors once and drops the .bin.
        "dir": "bge-m3",
        "repo": "BAAI/bge-m3",
        "revision": "5617a9f61b028005a4858fdac845db406aefb181",
        "allow_patterns": COMMON
        + [
            "config_sentence_transformers.json",
            "pytorch_model.bin",
            "sentencepiece.bpe.model",
        ],
        "required": ["config.json", "tokenizer.json"],
        "convert_bin_to_safetensors": True,
    },
    {
        "dir": "mxbai-embed-large-v1",
        "repo": "mixedbread-ai/mxbai-embed-large-v1",
        "revision": "b33106f585b9ce46904ad7443a3b52b7a63e231c",
        "allow_patterns": COMMON
        + [
            "sentence_bert_config.json",
            "model.safetensors",
            "vocab.txt",
        ],
        "required": ["config.json", "tokenizer.json", "model.safetensors"],
    },
]


def convert_bin_to_safetensors(directory: str) -> None:
    import torch
    from safetensors.torch import save_file

    bin_path = os.path.join(directory, "pytorch_model.bin")
    out_path = os.path.join(directory, "model.safetensors")
    print(f"Converting {bin_path} -> {out_path}", flush=True)
    state = torch.load(bin_path, map_location="cpu", mmap=True, weights_only=True)
    if not all(tensor.is_contiguous() for tensor in state.values()):
        state = {name: tensor.contiguous() for name, tensor in state.items()}
    save_file(state, out_path, metadata={"format": "pt"})
    del state
    os.remove(bin_path)


def main(target_dir: str) -> None:
    for model in MODELS:
        destination = os.path.join(target_dir, model["dir"])
        os.makedirs(destination, exist_ok=True)
        print(
            f"Downloading {model['repo']} @ {model['revision']} -> {destination}",
            flush=True,
        )
        snapshot_download(
            repo_id=model["repo"],
            revision=model["revision"],
            local_dir=destination,
            allow_patterns=model["allow_patterns"],
        )
        if model.get("convert_bin_to_safetensors"):
            convert_bin_to_safetensors(destination)
        required = list(model["required"])
        if "model.safetensors" in required or model.get("convert_bin_to_safetensors"):
            required.append("model.safetensors")
        missing = [
            name
            for name in required
            if not os.path.isfile(os.path.join(destination, name))
        ]
        if missing:
            raise SystemExit(
                f"{model['repo']}: required files missing after download: {missing}"
            )


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "/models")
