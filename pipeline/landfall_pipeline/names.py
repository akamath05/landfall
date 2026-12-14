"""Title case for names that CMS and FEMA publish in capitals.

Spark's initcap lowercases everything after the first letter of a word, which
turns HCA into Hca and 1ST into 1St. This keeps acronyms upper case, lowercases
short joining words and ordinal suffixes, and leaves mixed-case input alone.
"""

import re

ACRONYMS = {
    # Health systems and universities.
    "ACH", "AMG", "ARH", "BHC", "CAH", "CHI", "CMC", "DCH", "ECU", "FMOL", "HCA",
    "HSHS", "JFK", "LSU", "LTAC", "LTACH", "MCG", "MUSC", "NMC", "NYU", "OHSU",
    "OSF", "PHS", "PIH", "SGMC", "SSM", "UAB", "UAMS", "UC", "UCI", "UCLA", "UCSF",
    "UF", "UNC", "UNM", "UPMC", "USC", "UT", "UTMB", "UVA", "VA",
    # Schools, churches and civic groups.
    "BOCES", "CUSD", "ESC", "HS", "ISD", "LDS", "MS", "PS", "UCC", "UCPS", "UFSD",
    "UMC", "USD", "VFW", "YMCA", "YWCA", "UAW",
    # Places, addresses, companies.
    "DC", "NE", "NW", "NY", "PO", "SE", "SW", "TX", "US", "USA",
    "DBA", "LLC", "LLP", "LP", "PLLC", "MD",
    "II", "III", "IV",
}
# Health systems that write their name as one word.
BRANDS = {b.upper(): b for b in [
    "AdventHealth", "AllianceHealth", "BayCare", "BayHealth", "CarePoint", "CentraCare",
    "ChristianaCare", "EvergreenHealth", "FirstHealth", "HealthONE", "HonorHealth",
    "MaineHealth", "MarinHealth", "MedStar", "MemorialCare", "MercyHealth", "MercyOne",
    "MetroHealth", "MultiCare", "OhioHealth", "PeaceHealth", "ProMedica", "ThedaCare",
    "TidalHealth", "TriStar", "UChicago", "UCHealth", "UnityPoint", "WakeMed", "WellStar",
]}
SMALL = {"and", "at", "for", "in", "of", "on", "the", "to"}

_WORD = re.compile(r"[A-Za-z]+(?:'[A-Za-z]+)?")


def title_case(s: str | None) -> str | None:
    if s is None:
        return None
    s = " ".join(s.split())
    if s != s.upper():
        return s
    first = True

    def fix(m: re.Match) -> str:
        nonlocal first
        w = m.group(0)
        upper = w.upper()
        after_digit = m.start() > 0 and s[m.start() - 1].isdigit()
        if after_digit:
            out = w.lower()
        elif upper in BRANDS:
            out = BRANDS[upper]
        elif upper in ACRONYMS:
            out = upper
        elif not first and w.lower() in SMALL:
            out = w.lower()
        elif len(w) > 3 and upper.startswith("MC"):
            out = "Mc" + w[2].upper() + w[3:].lower()
        elif len(w) > 2 and w[1] == "'" and upper[0] in "OD":
            out = upper[:3] + w[3:].lower()
        else:
            out = w[0].upper() + w[1:].lower()
        first = False
        return out

    return _WORD.sub(fix, s)
