# Génération de la documentation (AsciiDoc + PlantUML via asciidoctor-diagram)
# Prérequis local : gem install asciidoctor asciidoctor-diagram asciidoctor-diagram-plantuml asciidoctor-pdf
# Alternative sans installation : make html-docker
DOCS   := docs
OUT    := build/docs
IMAGE  := asciidoctor/docker-asciidoctor:1.80

.PHONY: html pdf html-docker clean

html:
	asciidoctor -r asciidoctor-diagram -D $(OUT) $(DOCS)/index.adoc

pdf:
	asciidoctor-pdf -r asciidoctor-diagram -D $(OUT) $(DOCS)/index.adoc

html-docker:
	docker run --rm -v $(CURDIR):/documents $(IMAGE) \
	  asciidoctor -r asciidoctor-diagram -D $(OUT) $(DOCS)/index.adoc

clean:
	rm -rf build
