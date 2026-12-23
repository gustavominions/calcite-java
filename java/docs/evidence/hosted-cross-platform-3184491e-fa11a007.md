# exact hosted Linux and Windows inventory

[GitHub Actions 51433786790](https://github.com/gustavominions/calcite-java/actions/runs/51433786790), all 22 jobs completed successfully. The
[consolidation job](https://github.com/gustavominions/calcite-java/actions/runs/51433786790/job/158941838237)
ran the native-full gate on the same archived Java class build
`fa11a0076941927752ed7bd92f119a13b99f5e88` and source reference
`3184491e0766ede4617a67c5fac9d27176457cb8`.

| Host | Calx matches | Vanilla matches | Vanilla differences | Platform excluded |
| --- | ---: | ---: | ---: | ---: |
| Linux | 85,591 | 85,585 | 6 | 385 |
| Windows | 85,556 | 85,550 | 6 | 420 |

The approved union contains 85,976 unique sealed cases. The native-full
gate rejected missing/duplicated cases and cross-profile input; no
playable-server claim is made.

The full machine-readable report is retained as GitHub Actions artifact
`java-cross-platform-calx-evidence`, ID 17704959473, archived SHA-256
`76a006f2c97ea1d2c49a36675a98c68711b9368d0ca86801d066c2d1372ece10`.
This file summarizes the verified job log and the official artifact
metadata; it is not a replacement copy of the artifact.
