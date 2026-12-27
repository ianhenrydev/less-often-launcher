# Offline quote corpus

`app/src/main/assets/quotes.json` holds 149 short quotes. One is shown on each countdown. They are bundled with the app: nothing is generated or downloaded at runtime.

## Stoic quotes

143 quotes come from public-domain English translations. Each is one complete sentence, copied by script from the source text and matched to its section, rather than taken from a quotation site. Only typography was changed: curly apostrophes became straight ones, and `--` became an em dash.

- **Marcus Aurelius**, *Meditations*, translated by George Long: [Project Gutenberg 15877](https://www.gutenberg.org/ebooks/15877). Cited by book and section.
- **Epictetus**, *Enchiridion*, translated by Thomas Wentworth Higginson: [Project Gutenberg 45109](https://www.gutenberg.org/ebooks/45109).
- **Epictetus**, *The Golden Sayings*, translated by Hastings Crossley: [Project Gutenberg 871](https://www.gutenberg.org/ebooks/871). The appended fragments of doubtful attribution are not used.
- **Seneca**, *Minor Dialogues*, translated by Aubrey Stewart: [Project Gutenberg 64576](https://www.gutenberg.org/ebooks/64576).
- **Seneca**, *Moral Letters to Lucilius* 1–49, translated by Richard M. Gummere (1917): [Wikisource](https://en.wikisource.org/wiki/Moral_letters_to_Lucilius).

"Public domain" here means in the United States. Gummere died in 1969, so his translation may still be protected in countries where copyright lasts for the author's life plus 70 years. Check this before distributing the app elsewhere.

## Original quotes

Six aphorisms were written for the project in 2026 and are attributed to **Less Often project, 2026**. To the extent copyright or related rights exist in them, the project dedicates them to the public domain under [CC0 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/). Full legal text: https://creativecommons.org/publicdomain/zero/1.0/legalcode.

## Rules for the file

Every entry has a unique ID, unique text of at most 200 characters, an attribution, a license and a source. Unit tests enforce this. The chosen ID is saved before display, so the same quote never appears twice in a row, even after a cancellation or restart.
