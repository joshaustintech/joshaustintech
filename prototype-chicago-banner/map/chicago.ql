[out:json][timeout:120][bbox:41.8655,-87.6625,41.9015,-87.5980];
(
 way["building"]; relation["building"]["type"="multipolygon"];
 way["building:part"]; relation["building:part"];
 way["highway"~"^(motorway|trunk|primary|secondary|tertiary|residential|unclassified|motorway_link|trunk_link|primary_link|secondary_link)$"];
 way["railway"~"^(rail|subway|light_rail)$"];
 way["natural"="water"]; relation["natural"="water"]; way["waterway"]; way["natural"="coastline"];
 way["leisure"="park"]; relation["leisure"="park"];
);
out body geom;
