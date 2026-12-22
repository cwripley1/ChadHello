"""Downloads Arizona's public school numbers into two files in app/src/main/assets.

school_locations.csv has everything about Phoenix-area schools, so the app can find them offline.
arizona_schools.csv has math and lunch numbers for every neighborhood school in the state, by federal
school ID, for schools the app finds with its live search.

    python tools/build_school_locations.py

Locations and student race come from the National Center for Education Statistics (public domain, no key).
Math and lunch numbers are the Arizona Department of Education's, republished by the
Maricopa Association of Governments. The two are matched by federal school ID.

For a newer school year, change LAYER, STATE and FISCAL_YEAR, rerun, and update the years
shown in NearestHomeScreen.kt. Layer IDs vary by year, so check the service pages first.
"""
import json
import os
import sys
import urllib.parse
import urllib.request

LAYER = ("https://nces.ed.gov/opengis/rest/services/K12_School_Locations/"
         "EDGE_ADMINDATA_PUBLICSCH_2425/MapServer/1")
# PHOENIX is the city and a few miles around it. Charter, special-purpose and online schools
# are left out because they don't serve a neighborhood.
PHOENIX = "CNTY='04013' AND LATCOD BETWEEN 33.2 AND 34.0 AND LONCOD BETWEEN -112.5 AND -111.8"
NEIGHBORHOOD_SCHOOLS = " AND ".join([
    "CHARTER_TEXT='No'", "SCHOOL_TYPE_TEXT='Regular School'", "VIRTUAL<>'Full Virtual'",
    "SY_STATUS_TEXT NOT IN ('Closed','Inactive','Future')",
    "GSLO NOT IN ('M','N')", "GSHI NOT IN ('PK','KG')",
])
GRADES = {"PK": -1, "KG": 0}

# Asian, two or more races, White, Hispanic, Black, Native American, Pacific Islander
RACES = ["AS", "TR", "WH", "HI", "BL", "AM", "HP"]

STATE = "https://geo.azmag.gov/arcgis/rest/services/readon/ExploreAZSchools2025/MapServer"
SCHOOLS, ASSESSMENTS, LUNCH = 1, 4, 5  # tables in STATE
FISCAL_YEAR = 2025
MATH = 677
USER_AGENT = "ChadHello data script (+https://github.com/cwripley1/ChadHello)"


def query(layer, where, fields, order):
    """Every matching row, a page at a time."""
    rows = []
    while True:
        params = urllib.parse.urlencode({
            "where": where, "outFields": fields, "returnGeometry": "false", "orderByFields": order,
            "resultOffset": len(rows), "resultRecordCount": 2000, "f": "json",
        })
        request = urllib.request.Request(f"{layer}/query?{params}", headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(request, timeout=90) as response:
            data = json.load(response)
        if "features" not in data:
            sys.exit(f"Bad response: {str(data)[:300]}")
        rows += [feature["attributes"] for feature in data["features"]]
        if not data["features"] or not data.get("exceededTransferLimit"):
            return rows


def percent(share):
    return int(share * 100 + 0.5)


def breakdown(school):
    """Percent of students in each of RACES, like 14/8/52/20/5/1/0, or blank if any count is missing."""
    counts = [school[race] for race in RACES]
    if any(count is None or count < 0 for count in counts) or not sum(counts):
        return ""
    return "/".join(str(percent(count / sum(counts))) for count in counts)


def state_numbers():
    """Math passing %, lunch % and whether lunch is an estimate, by federal school ID; and the state math average."""
    results = f"FiscalYear={FISCAL_YEAR} AND ContentArea={MATH} AND TestLevel=0 AND Subgroup=0"
    fields = "SchoolEntityID,Num_Tested,PCT_Passing,PCT_Redacted"
    # PCT_Redacted is 1 when the whole result is hidden for privacy. In between, only the breakdown is.
    math = {row["SchoolEntityID"]: percent(row["PCT_Passing"])
            for row in query(f"{STATE}/{ASSESSMENTS}", results + " AND EntityType='School'", fields, "OBJECTID")
            if row["Num_Tested"] and row["PCT_Redacted"] != 1}
    [state] = query(f"{STATE}/{ASSESSMENTS}", results + " AND EntityType='State' AND EntityClass='All'", fields, "OBJECTID")
    # Schools in the Community Eligibility Provision don't collect applications, so theirs are estimates.
    lunch = {row["SchoolEntityID"]: (percent(row["PCT_FRL"]), int((row["ProgramPart"] or "").startswith("Community")))
             for row in query(f"{STATE}/{LUNCH}", f"FiscalYear={FISCAL_YEAR}", "SchoolEntityID,PCT_FRL,ProgramPart", "OBJECTID")
             if row["PCT_FRL"] is not None}
    numbers = {}
    for row in query(f"{STATE}/{SCHOOLS}", "NCESSCHID <> ''", "NCESSCHID,SchoolEntityID", "OBJECTID"):
        entity = row["SchoolEntityID"]
        numbers[row["NCESSCHID"].strip()] = (math.get(entity, ""), *lunch.get(entity, ("", "")))
    return numbers, percent(state["PCT_Passing"])


def write(name, lines):
    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", name)
    with open(out, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")
    print(f"{name}: {os.path.getsize(out):,} bytes")


def write_statewide(numbers):
    schools = query(LAYER, f"LSTATE='AZ' AND {NEIGHBORHOOD_SCHOOLS}", "NCESSCH", "NCESSCH")
    lines = ["# Arizona public district schools, 2024-25. Generated by tools/build_school_locations.py.",
             "# federal school ID,% passing math,% free or reduced lunch,1 if lunch is estimated",
             "# Schools with neither number are left out. Lunch tops out at 98, meaning 98 or more. Blank means not reported."]
    for school in schools:
        row = numbers.get(school["NCESSCH"], ("", "", ""))
        if row[:2] != ("", ""):
            lines.append(",".join(str(value) for value in (school["NCESSCH"], *row)))
    write("arizona_schools.csv", lines)
    print(f"{len(lines) - 3} of {len(schools)} schools have numbers")


def main():
    schools = query(LAYER, f"{PHOENIX} AND {NEIGHBORHOOD_SCHOOLS}", "NCESSCH,SCH_NAME,GSLO,GSHI,LATCOD,LONCOD," + ",".join(RACES), "NCESSCH")
    numbers, state_math = state_numbers()
    lines = ["# Public district schools, 2024-25. Generated by tools/build_school_locations.py.",
             f"# State average passing math: {state_math}%",
             "# name,lowest grade,highest grade,latitude,longitude,% passing math,% free or reduced lunch,1 if lunch is estimated,% by race",
             "# Races are Asian/two or more/White/Hispanic/Black/Native American/Pacific Islander.",
             "# Grade -1 is preschool and 0 is kindergarten. Lunch tops out at 98, meaning 98 or more. Blank means not reported."]
    for school in schools:
        name = " ".join(school["SCH_NAME"].split())
        if name.isupper():
            name = name.title().replace(" Of ", " of ")
        low, high = (GRADES[g] if g in GRADES else int(g) for g in (school["GSLO"], school["GSHI"]))
        lines.append(f"{name},{low},{high},{round(school['LATCOD'], 5)},{round(school['LONCOD'], 5)},"
                     + ",".join(str(value) for value in numbers.get(school["NCESSCH"], ("", "", "")))
                     + "," + breakdown(school))
    write("school_locations.csv", lines)
    print(f"{len(schools)} schools, state math average {state_math}%")
    print("race", sum(breakdown(school) != "" for school in schools))
    for label, column in (("math", 0), ("lunch", 1)):
        print(label, sum(numbers.get(school["NCESSCH"], ("", "", ""))[column] != "" for school in schools))
    write_statewide(numbers)


if __name__ == "__main__":
    main()
