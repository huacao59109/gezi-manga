# Model Attribution

This repository includes support for an experimental manga panel detection model that is fetched separately during local setup and release packaging.

## Panel Detection Model

- Model: `leoxs22/manga-panel-detector-yolo26n`
- Source: <https://huggingface.co/leoxs22/manga-panel-detector-yolo26n>
- Local asset filename: `data/src/main/assets/panel_detector/model.tflite`

If you use this model, please cite:

```bibtex
@misc{leoxs22_manga_panel_detector_2026,
    author={Leandro Narosky},
    title={{Manga Panel and Text Detector (YOLO26-nano)}},
    year={2026},
    publisher={Hugging Face},
    url={https://huggingface.co/leoxs22/manga-panel-detector-yolo26n}
}
```

## Dataset Attribution

This model was trained on Manga109-s. Please cite:

```bibtex
@article{multimedia_aizawa_2020,
    author={Kiyoharu Aizawa and Azuma Fujimoto and Atsushi Otsubo and Toru Ogawa and Yusuke Matsui and Koki Tsubota and Hikaru Ikuta},
    title={Building a Manga Dataset ``Manga109'' with Annotations for Multimedia Applications},
    journal={IEEE MultiMedia},
    volume={27},
    number={2},
    pages={8--18},
    doi={10.1109/mmul.2020.2987895},
    year={2020}
}

@article{mtap_matsui_2017,
    author={Yusuke Matsui and Kota Ito and Yuji Aramaki and Azuma Fujimoto and Toru Ogawa and Toshihiko Yamasaki and Kiyoharu Aizawa},
    title={Sketch-based Manga Retrieval using Manga109 Dataset},
    journal={Multimedia Tools and Applications},
    volume={76},
    number={20},
    pages={21811--21838},
    doi={10.1007/s11042-016-4020-z},
    year={2017}
}
```

## Single-panel super-resolution

The optional Real-CUGAN models for the single-panel reader are Bilibili's SE 2× conservative and Pro 2× denoise3x weights. The latter also enlarges by 2×. The reader uses the [NCNN weights at revision 395302c](https://github.com/nihui/realcugan-ncnn-vulkan/tree/395302c5c70f1bff604c974e92e0a87e45c9f9ee/models), converted to LiteRT with `tools/realcugan/convert.py`. Both upstream MIT notices ship in `assets/realcugan/LICENSE.txt`. See the [original Real-CUGAN project](https://github.com/bilibili/ailab/tree/main/Real-CUGAN).

The waifu2x art 2× model without denoising was converted from [nagadomi/waifu2x at cc385f9](https://github.com/nagadomi/waifu2x/tree/cc385f97a9debfe611316aabfd5d8bb30ba2dbeb) using [convert.py](tools/waifu2x/convert.py). The [waifu2x MIT notice](data/src/main/assets/waifu2x/LICENSE.txt) and the [Real-CUGAN notices](data/src/main/assets/realcugan/LICENSE.txt) ship with their respective assets.

## Notes

- The detector weights are separate from the application source. The [model card](https://huggingface.co/leoxs22/manga-panel-detector-yolo26n#license) identifies AGPL-3.0. Review the model license before distributing any APK containing these weights.
- The detector is fetched before building and packaged inside the APK for offline use. The SHA-256 of the R26 detector is `b1a7d8d4492e04a777ae0d3efd9dc1fbd6e8f361971eadb813279ce3dfd1b464`.

- The panel detector model binary is not committed to git.
- Contributors should follow the setup instructions in [CONTRIBUTING.md](./CONTRIBUTING.md) when placing the local asset.
