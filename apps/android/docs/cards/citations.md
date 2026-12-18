# Card Citation Badges and Direct PDF Links

Every research backed card and widget in Open Health renders through the shared `DomainCard` template (`cards/core/CardKit.kt`). Citation badges are built directly into that template so any existing or future card gets live, tappable links automatically without repeating URL or intent code in individual screens.

## Source kinds and verification standard

Every entry in `CitationRegistry.kt` (`138` unique studies, standards, and genetic databases) is live verified over HTTPS before being added and tagged honestly with its real destination type:

1. `PDF` (`30` entries): verified direct open access PDFs confirmed to return HTTP `200` and raw `%PDF-` bytes (Nature OA, Frontiers OA, PLOS ONE OA, CDC, FAO, Cambridge OA, IEEE OA, medRxiv, Harvard ADS, and institutional archives). Tapping opens the PDF directly in your PDF viewer or browser without hitting a paywall or wrapper page.
2. `ARXIV`: verified direct arXiv PDFs (`https://arxiv.org/pdf/...`), rendered with a crossed chi emblem.
3. `PMC` (`33` entries): free open access full text articles hosted on NIH PubMed Central (`https://pmc.ncbi.nlm.nih.gov/articles/PMC.../`), rendered with an open journal emblem. Kept distinct from `PDF` so users never hit an HTML page expecting an immediate binary PDF.
4. `WIKIPEDIA` (`18` entries): verified `https://en.wikipedia.org/wiki/...` articles for foundational textbooks, statistical methods, hardware standards, and community databases (`Allen & Coggan 2006`, `Batschelet 1981`, `Box 1970`, `Efron 1993`, `IEEE 1139`, `Plett 2015`, `SNPedia`, `ClinVar`). Rendered with a serif `W` emblem that deep links straight into the Wikipedia Android app when installed.
5. `PUBMED` (`57` entries): verified NIH PubMed abstract records (`https://pubmed.ncbi.nlm.nih.gov/<pmid>/`) for paywalled journal articles, rendered with a `PM` monogram.

Inside every card's expanded `how this works` drawer, a `REFERENCES` section displays the full verified paper title, the primary source button (`Direct PDF`, `arXiv PDF`, `Free Full Text`, `PubMed`, or `Wikipedia`), and a secondary `W` Wikipedia chip whenever a companion concept article exists. Links route through `LocalCitationOpener` so a local or OpenCloud cached in app PDF viewer can replace the default external browser intent cleanly later.

## Template rule for new cards and widgets

Whenever adding a new card or widget:

1. Add any new study or reference to `CitationRegistry.all` in `cards/core/CitationRegistry.kt` using an exact permanent HTTPS URL (never temporary signed URLs with `Expires=` or `X-Amz-Signature`, and never mark an HTML landing page as `CitationSourceKind.PDF`).
2. Pass `citation = "Author Year"` (compound delimiters `·`, `/`, `;`, or parenthesized lists are parsed automatically) or explicit `citations = listOf(...)` into `DomainCard(...)`.
3. Add the citation string to `CitationRegistryTest.kt` and run `:app:testLiteDebugUnitTest --tests 'md.thomas.openoura.cards.core.CitationRegistryTest'` to guarantee zero unresolved tokens.
