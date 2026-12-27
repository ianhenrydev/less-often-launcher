# Bundled paintings

`app/src/main/assets/art/` holds 12 landscape paintings. One is shown behind each countdown, never the same one twice in a row. They are bundled with the app: nothing is downloaded at runtime.

Each museum publishes its image under [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/) through its open access program. The images were cropped to a tall phone shape, resized and saved as WebP; the colors were not changed.

| Painting | Artist | Date | Museum | License |
| --- | --- | --- | --- | --- |
| [Twilight in the Wilderness](https://clevelandart.org/art/1965.233) | Frederic Edwin Church | 1860 | Cleveland Museum of Art | CC0 1.0 |
| [Mount Starr King, Yosemite](https://clevelandart.org/art/1922.684) | Albert Bierstadt | 1866 | Cleveland Museum of Art | CC0 1.0 |
| [Haverstraw Bay](https://clevelandart.org/art/2011.43) | Sanford Robinson Gifford | 1868 | Cleveland Museum of Art | CC0 1.0 |
| [Point Judith, Rhode Island](https://clevelandart.org/art/1970.161) | Martin Johnson Heade | 1867–68 | Cleveland Museum of Art | CC0 1.0 |
| [A Winter Sky](https://clevelandart.org/art/1927.388) | George Inness | 1866 | Cleveland Museum of Art | CC0 1.0 |
| [June Day](https://clevelandart.org/art/1915.691) | William Trost Richards | 1870 | Cleveland Museum of Art | CC0 1.0 |
| [Sunset on the River Oise](https://clevelandart.org/art/1964.289) | Charles François Daubigny | 1866 | Cleveland Museum of Art | CC0 1.0 |
| [Autumn, a Wood Path](https://clevelandart.org/art/1922.220) | Sanford Robinson Gifford | 1876 | Cleveland Museum of Art | CC0 1.0 |
| [Kauterskill Clove, Catskill Mountains](https://www.artic.edu/artworks/97291) | Sanford Robinson Gifford | 1880 | Art Institute of Chicago | CC0 1.0 |
| [An October Day in the White Mountains](https://clevelandart.org/art/1967.5) | John Frederick Kensett | 1854 | Cleveland Museum of Art | CC0 1.0 |
| [Fir Trees and Storm Clouds](https://clevelandart.org/art/1982.37) | Albert Bierstadt | c. 1870 | Cleveland Museum of Art | CC0 1.0 |
| [Water Lilies](https://www.artic.edu/artworks/16568) | Claude Monet | 1906 | Art Institute of Chicago | CC0 1.0 |

`art.json` lists the same details for the app. Unit tests check that every listed image exists and has a license, museum and source.
