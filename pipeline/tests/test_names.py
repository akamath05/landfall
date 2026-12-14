from landfall_pipeline.names import title_case


def test_acronyms_and_brands_keep_their_case():
    assert title_case("HCA FLORIDA FAWCETT HOSPITAL") == "HCA Florida Fawcett Hospital"
    assert title_case("ADVENTHEALTH PORT CHARLOTTE") == "AdventHealth Port Charlotte"
    assert title_case("WINSTON-SALEM VA") == "Winston-Salem VA"


def test_joining_words_ordinals_and_prefixes():
    assert title_case("UT HEALTH EAST TEXAS AT TYLER") == "UT Health East Texas at Tyler"
    assert title_case("THE UNIVERSITY OF TEXAS") == "The University of Texas"
    assert title_case("900 23RD ST NW") == "900 23rd St NW"
    assert title_case("MCLEOD HEALTH CHERAW") == "McLeod Health Cheraw"
    assert title_case("O'CONNOR HOSPITAL") == "O'Connor Hospital"
    assert title_case("ST. JOSEPH'S HOSPITAL") == "St. Joseph's Hospital"


def test_mixed_case_input_is_left_alone():
    assert title_case("UCHealth  Highlands Ranch") == "UCHealth Highlands Ranch"
    assert title_case(None) is None
