"""Minimale geografische rekenhulp.

Over de schaal van een Nederlandse snelweg is de bolbenadering ruim nauwkeurig
genoeg: de fout ten opzichte van een ellipsoïde is hier enkele meters op een
kilometer, terwijl GPS in de auto zelf al 5-10 m afwijkt.
"""

import math

EARTH_RADIUS_METERS = 6_371_000.0

#: Meters per graad breedte; ook gebruikt voor de bounding-box-prefilter.
METERS_PER_DEGREE_LAT = 111_320.0


def distance_meters(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    d_lat = math.radians(lat2 - lat1)
    d_lon = math.radians(lon2 - lon1)
    a = (
        math.sin(d_lat / 2) ** 2
        + math.cos(math.radians(lat1)) * math.cos(math.radians(lat2)) * math.sin(d_lon / 2) ** 2
    )
    return 2 * EARTH_RADIUS_METERS * math.asin(math.sqrt(min(max(a, 0.0), 1.0)))


def bearing_degrees(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Kompasrichting van punt 1 naar punt 2, in graden (0 = noord, 90 = oost)."""
    d_lon = math.radians(lon2 - lon1)
    y = math.sin(d_lon) * math.cos(math.radians(lat2))
    x = math.cos(math.radians(lat1)) * math.sin(math.radians(lat2)) - math.sin(math.radians(lat1)) * math.cos(
        math.radians(lat2)
    ) * math.cos(d_lon)
    return (math.degrees(math.atan2(y, x)) + 360.0) % 360.0


def angle_difference(a: float, b: float) -> float:
    """Kleinste hoek tussen twee kompasrichtingen (0-180 graden)."""
    diff = abs(a - b) % 360.0
    return 360.0 - diff if diff > 180.0 else diff
