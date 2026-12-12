# Tested phones

The phones people have run a guest on, with what they saw. One list per guest: open the one you want.
A row is about a chip (SoC), so it also speaks for other phones with the same chip (iOS 27 is the exception, below).

<details>
<summary><b>iOS 27 (native, experimental)</b>: 8 chips, 35 phones</summary>

Runs on the phone's own kernel interfaces, not in QEMU: a Snapdragon phone with an Adreno GPU. Phones of one chip differ (speed, heat, a foldable's touch), so a report is wanted from every phone model: the app offers it unless your model is named here.

| Phone | SoC | GPU | What the reports say |
| --- | --- | --- | --- |
| Samsung SM-S938B | SM8750 | Adreno 830 | Galaxy S25 Ultra. |
| Samsung SM-S928B | SM8650 | Adreno 750 | 15 reports: iOS 27 ran 19 min on Android 17 with 4 GB; first picture after 1 min 21 s; free memory went down to 1101 MB; the reporter calls it very slow. A Samsung SM-S928U: ran 21 min on Android 17 with 4 GB; first picture after 1 min 11 s; the phone reached thermal status critical; free memory went down to 1801 MB. A OnePlus PJD110: ran 11 min on Android 16 with 4 GB; first picture after 2 min; free memory went down to 2097 MB; the reporter calls it quite laggy. An OPPO OPD2402: ran 21 min on Android 17 with 4 GB; first picture after 1 min 41 s; free memory went down to 1120 MB. A OnePlus CPH2581: ran 20 min on Android 17 with 4 GB; first picture after 1 min 15 s; the phone reached thermal status severe; free memory went down to 2080 MB; the reporter calls it laggy. A Nubia NX721J: ran 21 min on Android 15 with 4 GB; first picture after 55 s; free memory went down to 1273 MB. A OnePlus CPH2691: ran 14 min on Android 17 with 4 GB; first picture after 2 min 17 s; free memory went down to 618 MB; the reporter calls it slow and unresponsive. A Samsung SM-S921U: ran 15 min on Android 17 with 3 GB; first picture after 1 min 32 s; free memory went down to 592 MB; the reporter calls it very slow at times. A OnePlus CPH2645: ran 22 min on Android 17 with 4 GB; first picture after 1 min 41 s; free memory went down to 1230 MB; the reporter saw big stutters and a low frame rate. A Samsung SM-F741U: ran 1 h 56 min on Android 17 with 4 GB; first picture after 1 min 17 s; the phone reached thermal status critical; free memory went down to 964 MB. A Samsung SM-F741B: ran 17 min on Android 17 with 4 GB; first picture after 3 min 30 s; free memory went down to 850 MB. |
| Samsung SM-F971B | SM8850 | Adreno 840 | Nine reports: iOS 27 ran 17 min on Android 17 with 4 GB; first picture after 42 s; the phone reached thermal status severe; free memory went down to 1614 MB; touches are stretched sideways on the wide inner screen. A Samsung SM-F776U: ran 32 min on Android 17 with 4 GB; first picture after 34 s; free memory went down to 813 MB. A Samsung SM-F976B: ran 12 min on Android 17 with 4 GB; first picture after 45 s; the phone reached thermal status severe; free memory went down to 3671 MB. A Samsung SM-S948U: ran 16 min on Android 17 with 4 GB; first picture after 46 s; free memory went down to 827 MB. A Xiaomi 25098PN5AC: ran 11 min on Android 16 with 4 GB; first picture after 1 min 14 s; free memory went down to 1941 MB. A Xiaomi 25113PN0EI: ran 17 min on Android 17 with 4 GB; first picture after 1 min 59 s; free memory went down to 1093 MB. A Samsung SM-S948B: ran 15 min on Android 17 with 4 GB; first picture after 40 s; the phone reached thermal status severe; free memory went down to 552 MB. A Xiaomi 26077PC53G: ran 15 min on Android 17 with 4 GB; first picture after 50 s; free memory went down to 1846 MB. |
| Asus ASUS_AI2302 | SM8550 | Adreno 740 | Three reports: iOS 27 ran 15 min on Android 15 with 3 GB; first picture after 1 min 49 s; free memory went down to 405 MB. A Sony XQ-DQ54: ran 12 min on Android 17 with 4 GB; first picture after 1 min 47 s; free memory went down to 457 MB; the reporter calls it very slow. A Samsung SM-S918B: ran 10 min on Android 14 with 4 GB; first picture after 2 min 25 s; the phone reached thermal status severe; free memory went down to 1453 MB. |
| Motorola razr plus 2023 | SM8475 | Adreno 725 | Three reports: iOS 27 ran 11 min on Android 16 with 3 GB; first picture after 1 min 26 s; the phone reached thermal status severe; free memory went down to 270 MB; the reporter calls it very slow. A Realme RMX3709: ran 28 min on Android 16 with 4 GB; first picture after 4 min 18 s; free memory went down to 2468 MB. A Xiaomi A201XM: ran 18 min on Android 14 with 3 GB; first picture after 2 min 1 s; free memory went down to 591 MB. |
| Samsung SM-F966B | SM8750 | Adreno 830 | Seven reports: iOS 27 ran 12 min on Android 17 with 4 GB; first picture after 56 s; free memory went down to 997 MB. A Sony XQ-FS72: ran 10 min on Android 17 with 4 GB; first picture after 1 min 29 s; free memory went down to 275 MB. A OnePlus CPH2649: ran 21 min on Android 17 with 4 GB; first picture after 49 s; free memory went down to 1418 MB; the reporter calls it super slow. A Xiaomi 24122RKC7G: ran 11 min on Android 16 with 4 GB; first picture after 1 min 31 s; free memory went down to 3073 MB. A Samsung SM-S931B: ran 14 min on Android 17 with 4 GB; first picture after 54 s; free memory went down to 1268 MB. A Vivo V2454DA: ran 52 min on Android 17 with 4 GB; first picture after 1 min 37 s; free memory went down to 2185 MB. A OnePlus CPH2653: ran 10 min on Android 17 with 4 GB; first picture after 47 s; free memory went down to 2804 MB. |
| HONOR WKL-AN20 | SM8975 | Adreno 850 | One report: iOS 27 ran 22 min on Android 17 with 4 GB; first picture after 36 s; the phone reached thermal status severe; free memory went down to 2027 MB. |
| Xiaomi 23049PCD8G | SM7475 | Adreno 725 | One report: iOS 27 ran 18 min on Android 15 with 4 GB; first picture after 2 min 41 s; free memory went down to 1637 MB. |

</details>

<details>
<summary><b>iOS 27, rooted mode (experimental)</b>: 21 phones</summary>

The rooted mode starts iOS 27 on the phone's own kernel while Android is stopped, and it needs root. These are the reports of owners who ran it on a phone that has no port file here, so the app made one up: nobody else has run it on that model, and a model with more than one report shows what they agree on (mixed where they do not).

Read Back to Android before you try. No means the owner had to restart the phone by hand, or it restarted by itself. A dot means nobody tested that part. The phones that start come first, then those whose way back works.

| Phone | SoC | Android | Boot | Touch | 3D | Sound | Wi-Fi | Calls | SMS | Data | Camera | Back to Android | Note |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 2510DPC44G (annibale) | SM8750 | 17 | yes | yes | yes | yes | partly | · | · | partly | · | yes |  |
| Nubia NX741J (PQ85A01) | SM8850 | 16 | yes | yes | partly | partly | yes | no | no | no | · | yes |  |
| OnePlus PJD110 (OP5929L1) | SM8650 | 16 | yes | yes | yes | yes | yes | · | · | · | no | yes |  |
| Samsung SM-F731B (b5q) | SM8550 | 17 | yes | yes | · | · | · | · | · | · | · | yes |  |
| Samsung SM-F776U (b8q) | SM8850 | 17 | yes | yes | yes | partly | · | · | · | · | · | yes |  |
| Samsung SM-F976U (q8q) | SM8850 | 17 | yes | no | yes | · | · | · | · | yes | · | yes |  |
| Samsung SM-S901E (r0q) | SM8450 | 16 | yes | partly | no | yes | no | partly | · | partly | · | yes | 3 reports |
| Samsung SM-S908U1 (b0q) | SM8450 | 16 | yes | yes | yes | · | · | · | · | · | · | yes | The reporter calls it very slow. |
| Samsung SM-S937B (psq) | SM8750 | 15 | yes | mixed | · | no | · | partly | partly | partly | no | yes | 2 reports. The reporter calls it very slow. |
| Xiaomi 24129PN74G (dada) | SM8750 | 17 | yes | yes | no | · | yes | · | · | yes | · | yes |  |
| Xiaomi 24069RA21C (peridot) | SM8635 | 17 | yes | yes | partly | no | yes | · | · | · | · | partly |  |
| Xiaomi 24117RK2CG (zorn) | SM8650 | 16 | yes | yes | yes | no | yes | partly | yes | partly | no | partly |  |
| Xiaomi 25010PN30G (xuanyuan) | SM8750 | 17 | yes | yes | yes | · | partly | · | · | no | no | partly | The way back restarted the phone. |
| OnePlus CPH2653 (OP5D55L1) | SM8750 | 16 | yes | yes | yes | mixed | yes | mixed | mixed | no | no | mixed | 4 reports. On crDroid; the reporter says one start in two crashed the phone; the reporter saw picture errors and then a freeze; a later report from the same person says the crashes at the start came from a Magisk module (Yet Another Bootloop Protector) and stopped with it off. |
| Xiaomi 24122RKC7G (miro) | SM8750 | 16 | yes | yes | · | yes | yes | partly | yes | · | · | · |  |
| OnePlus CPH2649 (OP5D55L1) | SM8750 | 16 | yes | yes | partly | partly | yes | · | · | · | no | no |  |
| OnePlus CPH2655 (OP5D55L1) | SM8750 | 16 | yes | yes | yes | yes | yes | no | yes | yes | · | no |  |
| Sony XQ-DQ54 | SM8550 | 17 | yes | yes | yes | · | · | · | · | partly | · | no | The reporter calls it very slow. |
| Xiaomi 24115RA8EG (amethyst) | SM7635 | 16 | yes | yes | no | no | yes | · | · | partly | · | no |  |
| Xiaomi 25091RP04G (piano) | SM8750P | 17 | yes | no | yes | · | · | · | · | · | · | no |  |
| Samsung SM-S9010 (r0q) | SM8450 | 14 | no | · | · | · | · | · | · | · | · | · |  |

</details>

<details>
<summary><b>iOS 26</b>: 13 chips</summary>

Needs a GPU that passes the app's GPU check.

| Phone | SoC | GPU | What the reports say |
| --- | --- | --- | --- |
| Samsung SM-S938B | SM8750 | Adreno 830 | Galaxy S25 Ultra. |
| Xiaomi 25102PCBEG | SM8850 | Adreno 840 | Two reports: iOS 26 ran 10 min at the 2x screen, up to 46 fps. A Samsung SM-S948B at 3 GB: up to 60 fps in its busiest second, 10 to 15 fps in use; the phone reached thermal status critical. |
| Xiaomi 25053PC47I | SM8735 | Adreno 825 | One report: iOS 26 ran 25 min at the 2x screen, up to 53 fps in its busiest second (the reporter saw 3 to 5 fps most of the time); the setup took 4 h 18 min. |
| Xiaomi 24069PC21G | SM8635 | Adreno 735 | One report: ran 25 min at the 2x screen, up to 47 fps in its busiest second; the setup took 4 h 59 min; iOS 16 and watchOS not reported yet. |
| Samsung SM-A366E | SM6475 | Adreno 710 | One report: ran 15 min at the 2x screen with 3 GB for iOS 26, up to 2 fps, so barely usable; the setup took 2 h 57 min (DataMigration and the wallpaper 2 h 29 min); free memory went down to 715 MB. |
| Samsung SM-F926B | SM8350 | Adreno 660 | One report: iOS 26 ran 15 min on Android 15 at the 2x screen with 4 GB, up to 39 fps in its busiest second; its setup took 2 h 11 min (DataMigration and the wallpaper 1 h 53 min); the phone reached thermal status severe; free memory went down to 820 MB. |
| Nothing A059 | SM7635 | Adreno 810 (raytracing disabled) | Two reports: iOS 26 ran 30 min on Android 17 at the 2x screen with 4 GB, up to 14 fps in its busiest second, slow; its setup took 2 h 22 min (DataMigration and the wallpaper 2 h 5 min); free memory went down to 937 MB. A Nothing A059P at 6 GB: up to 35 fps, slow, touches not always taken; its setup took 7 h 28 min; free memory went down to 1160 MB. |
| OnePlus CPH2645 | SM8650 | Adreno 750 | One report: iOS 26 ran 10 min on Android 17 at the 3x screen with 6 GB, up to 53 fps in its busiest second; the phone reached thermal status critical; free memory went down to 358 MB, so 4 GB is safer. Some SM8650 phones restart during the iOS 26 setup (issue 92). |
| Motorola edge 70 | SM7750 | Adreno 722 | One report: iOS 26 ran 20 min at the 2x screen with 3 GB, up to 44 fps in its busiest second; its setup took 3 h 57 min; free memory went down to 202 MB. |
| Motorola razr ultra 2025 | SM8750 | Adreno 830 | One report: iOS 26 ran 10 min at the 2x screen with 4 GB, up to 55 fps; the setup took 1 h 51 min; free memory went down to 132 MB. |
| HONOR MTN-NX1 | SM6650 | Adreno 810 | One report: iOS 26 ran 1 h 25 min at the 2x screen with 6 GB, up to 26 fps; the setup took 2 h 13 min; free memory went down to 810 MB. |
| Google Pixel Fold | GS201 | Mali-G710 | One report, on the phone's own driver (r54p3, Android 17): iOS 26 ran 15 min at the 2x screen with 4 GB, up to 20 fps, slow; the setup took 6 h 59 min; free memory went down to 130 MB. |
| OnePlus CPH2661 | SM7675 | Adreno 735 | One report: iOS 26 ran 22 min on Android 16 with 3 GB, up to 44 fps in its busiest second; the setup took 3 h 32 min; free memory went down to 653 MB. |

</details>

<details>
<summary><b>watchOS</b>: 2 chips</summary>

The same GPU check as iOS 26.

| Phone | SoC | GPU | What the reports say |
| --- | --- | --- | --- |
| Samsung SM-S938B | SM8750 | Adreno 830 | Galaxy S25 Ultra. |
| Samsung SM-S931B | SM8750 | Adreno 830 | One report: watchOS ran 10 min, up to 56 fps; the setup took 13 min 33 s. |

</details>

<details>
<summary><b>iOS 16</b>: 62 chips</summary>

Does not use the GPU, so a row is about the chip alone.

| Phone | SoC | What the reports say |
| --- | --- | --- |
| Samsung SM-S938B | SM8750 | Galaxy S25 Ultra. |
| OnePlus CPH2745 | SM8850 | Two reports: iOS 16 ran 15 min on Android 17 at 7 GB, up to 27 fps; the setup took 1 h 11 min (disk build 39 min, first start 24 min); free memory went down to 1319 MB. A Xiaomi 25128PNA1C (Xiaomi 17 Ultra) at 4 GB: the setup took 1 h 6 min (disk build 22 min, first start 22 min). |
| vivo I2405 | SM8735 | Two reports: iOS 16 ran 10 min on Android 16 at 4 GB, up to 20 fps; the setup took 3 h 49 min (disk build 2 h 3 min, first start 1 h 40 min); the phone reached thermal status severe. A Nothing A024 at 7 GB: up to 3 fps; the setup took 1 h 40 min (disk build 55 min, first start 33 min). |
| HUAWEI LMR-LX9 | Kirin | One report: iOS 16 ran 10 min, up to 25 fps; the setup took 4 h 18 min (first start 2 h 20 min); the app reads only "Kirin" as this phone's SoC, so the row covers every phone that reports it. |
| Xiaomi Pad 7 2410CRP4CG | SM7675 | One report: iOS 16 ran 15 min, up to 21 fps; the setup took 1 h 19 min (first start 37 min). |
| Samsung SM-A566E | s5e8855 | One report: iOS 16 ran 10 min on Android 17 at 2 GB, up to 21 fps; the setup took 3 h 41 min (disk build 1 h 49 min, first start 1 h 38 min); free memory went down to 1020 MB. |
| Samsung SM-A556B | s5e8845 | One report: iOS 16 ran 15 min, up to 12 fps, the reporter says it lags; the setup took 5 h 35 min (disk build 4 h 22 min, first start 1 h 1 min). |
| Samsung SM-G990B2 | SM8350 | One report: iOS 16 ran 15 min, up to 37 fps. |
| Xiaomi 2511FPC34G | MT6899 | One report: iOS 16 ran 15 min, up to 46 fps. |
| Nothing A059 | SM7635 | One report: iOS 16 ran 40 min, up to 16 fps; the setup took 1 h 53 min (disk build 54 min, first start 54 min). |
| Xiaomi Redmi K20 Pro | SM8150 | One report: iOS 16 ran 10 min, up to 13 fps; the setup took 3 h 9 min (disk build 1 h 43 min, first start 1 h 11 min); free memory went down to 208 MB. |
| Infinix X6885 | MT6789 | One report: iOS 16 ran 35 min, up to 6 fps; the setup took 4 h 50 min (disk build 2 h 14 min, first start 1 h 54 min). |
| OPPO CPH2305 | SM8450 | One report: iOS 16 ran 15 min, up to 9 fps; the setup took 11 h 38 min (disk build 10 h 14 min on a hot phone, first start 1 h 3 min). |
| Samsung SM-S918B | SM8550 | One report: iOS 16 ran 45 min, up to 21 fps; the first start took 29 min; free memory went down to 709 MB. |
| OPPO CPH2159 | SM7125 | One report: iOS 16 ran 55 min, up to 34 fps. |
| Xiaomi 24040RN64Y | MT6769 | One report: iOS 16 ran 2 h 25 min, up to 39 fps. |
| Vivo V2250 | SM7325 | One report: iOS 16 ran 1 h 55 min, up to 11 fps; free memory went down to 661 MB. |
| Motorola moto g - 2026 | MT6835 | One report: iOS 16 ran 15 min, up to 37 fps; free memory went down to 182 MB. |
| OPPO CPH2179 | mt6765 | One report: iOS 16 ran 3 h 55 min, up to 36 fps, the reporter says it is very laggy and apps do not open by a tap; free memory went down to 333 MB. |
| Samsung SM-S928B | SM8650 | One report: iOS 16 ran 10 min, up to 24 fps; the phone reached thermal status severe. |
| Xiaomi 23122PCD1G | SM7435 | One report: iOS 16 ran 10 min, up to 9 fps; the setup took 3 h 6 min (disk build 1 h 39 min, first start 1 h 12 min). |
| Xiaomi 25062RN2DY | SM6225 | One report: iOS 16 ran 10 min, up to 9 fps; the setup took 4 h 15 min (disk build 2 h 25 min, first start 1 h 20 min); free memory went down to 466 MB. |
| Samsung SM-G975F | Exynos 9820 | Two reports: iOS 16 ran 10 min, up to 3 fps, very slow; the setup took 6 h 42 min (disk build 2 h 49 min, first start 3 h 39 min). A Samsung SM-G977N ran it 30 min, up to 24 fps, thermal status critical. |
| Xiaomi 25098RA98G | SM6475 | One report: iOS 16 ran 10 min, up to 15 fps; the setup took 4 h 9 min (disk build 2 h 29 min, first start 1 h 18 min); free memory went down to 266 MB. |
| Samsung SM-G998B | Exynos 2100 | One report: iOS 16 ran 25 min after a save was loaded, but only up to 1 fps, barely usable. |
| Samsung SM-S721B | s5e9945 | One report: iOS 16 ran 20 min, up to 51 fps; free memory went down to 722 MB. A Samsung SM-S921B (Galaxy S24) reached the home screen too, laggy. |
| Samsung SM-A127F | Exynos 850 | One report: iOS 16 ran 40 min, up to 26 fps; free memory went down to 160 MB. |
| Google Pixel 6 | Tensor | One report, on the test build 0.1.6-kgsl1: iOS 16 ran 25 min on Android 17 at 2 GB, up to 1 fps, very slow; a save took 19 min to load; free memory went down to 1137 MB. |
| Google Pixel 9a | Tensor G4 | One report: iOS 16 ran 55 min, up to 45 fps; free memory went down to 109 MB. |
| Blackview BV5300 Plus | MT8788 | One report: iOS 16 ran 15 min, up to 6 fps; the setup took 16 h 51 min (disk build 12 h 57 min, first start 3 h 1 min). |
| Samsung SM-A576B | s5e8865 | One report: iOS 16 ran 15 min, up to 32 fps; free memory went down to 668 MB. |
| Infinix X6528 | T606 | One report: iOS 16 ran 1 h 5 min, up to 26 fps; the setup took 5 h 30 min (disk build 2 h 43 min, first start 2 h 5 min). |
| itel S665L | T606/T616/T7200/T7250 | One report: iOS 16 ran 4 h 55 min, up to 35 fps; free memory went down to 707 MB; the app reads this chip's whole family name as the SoC, so the row covers every phone that reports it. |
| Samsung SM-S942B | s5e9965 | One report: iOS 16 ran 15 min, up to 31 fps; the setup took 1 h 40 min (disk build 28 min, first start 27 min); free memory went down to 788 MB. |
| HONOR DNY-NX9 | SM7550 | One report: iOS 16 ran 10 min, up to 13 fps; free memory went down to 1080 MB. |
| Google Pixel 10 Pro | Tensor G5 | One report: iOS 16 ran 15 min, up to 35 fps; the setup took 3 h 53 min (disk build 2 h 53 min, first start 47 min); free memory went down to 2804 MB. |
| OPPO CPH1911 | mt6771 | One report: iOS 16 ran 55 min on Android 10, up to 27 fps in the busiest second and 1-2 fps on the home screen; this CPU has no native mode, so iOS runs the slow way; free memory went down to 520 MB. |
| Samsung SM-X230 | MT8775 | One report: iOS 16 ran 2 h 25 min, up to 2 fps, very slow; the setup took 3 h 42 min (disk build 1 h 46 min, first start 1 h 41 min); thermal status critical; free memory went down to 744 MB. |
| Motorola edge 70 | SM7750 | One report: iOS 16 ran 30 min on Android 17 at 2 GB, up to 41 fps; its setup took 2 h 22 min (disk build 1 h 9 min, first start 1 h 5 min); free memory went down to 427 MB. |
| Google Pixel 7a | GS201 | One report: iOS 16 ran 30 min on Android 17 at 4 GB, up to 21 fps; the setup took 2 h 9 min (disk build 1 h 10 min, first start 45 min); free memory went down to 65 MB, so 2 GB is safer. |
| OPPO CPH2699 | SM6450 | One report: iOS 16 ran 10 min on Android 16 at 4 GB, up to 8 fps, slow; the setup took 7 h 49 min (disk build 3 h 57 min, first start 3 h 32 min); free memory went down to 1543 MB. |
| Xiaomi 23049PCD8G | SM7475 | One report: iOS 16 ran 30 min on Android 15 at 4 GB, up to 40 fps; the setup took 2 h 23 min (disk build 1 h 4 min, first start 1 h 9 min); free memory went down to 1470 MB. Some SM7475 phones restart during the iOS 26 setup (issue 92). |
| Xiaomi 22101316G | MT6877 | One report: iOS 16 ran 10 min on Android 16 at 2 GB, up to 16 fps; the setup took 2 h 50 min (disk build 1 h 32 min, first start 1 h 3 min); free memory went down to 1281 MB. |
| Xiaomi 2311DRK48G | MT6897 | One report: iOS 16 ran 20 min on Android 17 at 4 GB, up to 41 fps; the setup took 2 h 13 min (disk build 43 min, first start 49 min); free memory went down to 2212 MB. |
| Motorola moto g84 5G | SM6375 | One report: iOS 16 ran 10 min on Android 15 at 3 GB, up to 27 fps; the setup took 5 h 59 min (disk build 2 h 36 min, first start 3 h 2 min); free memory went down to 1109 MB. |
| Xiaomi 23100RN82L | MT6769V/CZ | One report, on 0.1.6: iOS 16 ran 25 min, up to 29 fps, with 7 GB for iOS on a 5.9 GB phone, at "severe" heat. |
| Samsung SM-M317F | Exynos 9611 | One report: iOS 16 ran 15 min, up to 28 fps; the first start took 2 h 37 min (the CPU lacks the fast mode's instructions, iOS is fully emulated). |
| Xiaomi 2407FPN8EG | MT6989 | One report: iOS 16 ran 10 min after a save was loaded, up to 15 fps; the setup took 4 h 49 min (disk build 2 h 24 min, first start 2 h 1 min). |
| Samsung SM-A546E | s5e8835 | One report: iOS 16 ran 20 min with 2 GB, but only up to 1 fps, barely usable; a save took 5 min 54 s to load. |
| HONOR ABR-NX1 | MT6855 | One report: iOS 16 ran 20 min, up to 6 fps, very slow, at "emergency" heat; the setup took 17 h 40 min (disk build 13 h 14 min, first start 4 h 8 min). |
| Xiaomi 25028RN03A | UMS9230E | One report: iOS 16 ran 10 min with 2 GB on a 4 GB phone, but only up to 1 fps, barely usable; the phone's own cleaner closed the app twice before. |
| Samsung SM-N770F | Exynos 9810 | One report: iOS 16 ran 2 h 25 min with 2 GB, up to 26 fps in its busiest second, fully emulated (the fast mode does not run on this chip), the reporter calls it very laggy; the setup took 10 h 8 min (disk build 8 h 5 min, first start 1 h 30 min); the phone reached thermal status critical; free memory went down to 664 MB. |
| Realme RMX3834 | UMS9230H | One report: iOS 16 ran 15 min with 2 GB on a 3.9 GB phone, but only up to 1 fps, barely usable. |
| TECNO LI9 | MT6833 | One report: iOS 16 ran 1 h 39 min with 4 GB, but only up to 1 fps; a save took 5 min to load. |
| Realme RMX3709 | SM8475 | One report: iOS 16 ran 25 min with 4 GB, up to 21 fps; the setup took 2 h 6 min (disk build 1 h 7 min, first start 45 min). |
| Xiaomi 2506BPN68G | MT6991 | One report: iOS 16 ran 10 min on Android 17 at 4 GB, up to 24 fps; the setup took 1 h 44 min (Download from Apple 2 min 20 s, Kernel with the iPhone's device tree 15 s, Build the iOS disk 56 min 30 s, Pack the disk 2 min 6 s, Set it up in the app 0 s, First start of iOS (once, about 40 min) 42 min 57 s); free memory went down to 2026 MB. |
| OPPO CPH2249 | MT6893 | One report: iOS 16 ran 55 min on Android 13 at 4 GB, up to 22 fps; the setup took 9 h 41 min (Download from Apple 21 min 12 s, Kernel with the iPhone's device tree 1 min 30 s, Build the iOS disk 7 h 4 min, Pack the disk 21 min 23 s, Set it up in the app 0 s, First start of iOS (once, about 40 min) 1 h 52 min); free memory went down to 3184 MB. |
| Sony SOG04 | SM6350 | One report: iOS 16 ran 25 min on Android 13 at 2 GB, up to 6 fps; the setup took 10 h 49 min (Build the iOS disk 4 h 40 min, Pack the disk 20 min 25 s, Set it up in the app 0 s, First start of iOS (once, about 40 min) 5 h 47 min); the phone reached thermal status severe; free memory went down to 343 MB; the reporter calls the performance not great. |
| Xiaomi 24095PCADG | MT6878 | One report: iOS 16 ran 25 min on Android 16 at 2 GB, up to 17 fps; free memory went down to 2086 MB. |
| INFINIX Infinix X1101B | MT8781V/CA | One report: iOS 16 ran 10 min on Android 14 at 2 GB, up to 14 fps; the setup took 5 h 30 min (Download from Apple 12 min 27 s, Kernel with the iPhone's device tree 59 s, Build the iOS disk 3 h 25 min, Pack the disk 5 min 36 s, Set it up in the app 0 s, First start of iOS (once, about 40 min) 1 h 46 min); free memory went down to 1631 MB. |
| Motorola motorola edge 20 pro | SM8250 | One report: iOS 16 ran 10 min on Android 17 at 4 GB, up to 14 fps; the setup took 2 h 59 min (Download from Apple 19 min 27 s, Kernel with the iPhone's device tree 42 s, Build the iOS disk 1 h 30 min, Pack the disk 2 min 33 s, Set it up in the app 0 s, First start of iOS (once, about 40 min) 1 h 6 min); free memory went down to 3231 MB. |
| Samsung SM-A146B | s5e8535 | One report: iOS 16 ran 55 min on Android 15 at 2 GB, up to 46 fps; the phone reached thermal status critical; free memory went down to 251 MB. |

</details>

<details>
<summary><b>Not supported yet</b>: 3 GPU families</summary>

A row without a SoC is a GPU family and covers every phone whose GPU name contains it.

| GPU | SoC | Guests | Why |
| --- | --- | --- | --- |
| Mali | any | iOS 26, watchOS | Most fail the GPU check (no VK_EXT_external_memory_host); one that passes runs, slowly so far. |
| PowerVR | any | iOS 26, watchOS | The GPU check fails (no VK_EXT_external_memory_host); not supported yet. |
| Xclipse | any | iOS 26, watchOS | The GPU check fails or the picture is wrong; not supported yet. |

</details>

## How a phone gets onto the list

After a guest has run on a phone for at least ten minutes and the phone's chip is not on that guest's list as
working, the app offers a "works" report: a prefilled GitHub issue that you read and submit yourself. The
issue is added here and then closed. A phone of a family listed as not supported that does run still gets
the offer, and its report corrects the row.

iOS 27 is different: a chip on its list is still offered the report, until your phone's model is named
there, because phones of one chip behave differently.

The rooted mode has its own list: a report is a GitHub issue the app prefills after a session, added to
`rooted-reports.json` by `tools/rooted-intake.py`.

The app reads `devices.json` (same folder as this file). This page is written from it and from
`rooted-reports.json` by `tools/devices-md.py`: change the JSON, not this page.
