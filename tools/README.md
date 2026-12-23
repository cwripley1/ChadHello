# School data

These scripts build the school files in `app/src/main/assets/`. Each script's opening comment explains how to run it.

| File | Source | How to change it |
|---|---|---|
| `school_zones.txt` | Kyrene's 2027-28 boundary maps | `build_school_zones.py` |
| `school_locations.csv` | Federal (NCES) and state data for Phoenix-area schools | `build_school_locations.py` |
| `arizona_schools.csv` | State math and lunch numbers for all of Arizona | `build_school_locations.py` |
| `school_ratings.csv` | GreatSchools scores | By hand |

Don't edit the generated files by hand, and don't commit Kyrene's map images.

## Updating for a new year

**Zones**
1. Run `build_school_zones.py`.
2. Update `school_zone_points.csv` in the app's test resources. It holds the expected schools at arbitrary points. Look them up separately from this script, so the test can catch its mistakes.

**School numbers**
1. Change the years in `build_school_locations.py`, and the matching school and district years in `NationalSchools.kt`. Keep the filters in those two files the same as well.
2. Run the script.
3. Update the years shown in `NearestHomeScreen.kt`, and `STATE_PASSING_MATH`.

**GreatSchools scores**
1. Edit `school_ratings.csv`.
2. Update the date shown in `NearestHomeScreen.kt`.

## About the sources

- Math and lunch numbers are the Arizona Department of Education's. They come from the Maricopa Association of Governments' public map server, because azed.gov blocks scripts.
- Don't copy GreatSchools scores into the generated files. Their API leaves out the 1-10 scores, and its terms don't allow storing the data.
- Another state's math and lunch numbers would need their own source.
