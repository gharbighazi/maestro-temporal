# Génération de la documentation (AsciiDoc + PlantUML via asciidoctor-diagram)
# Prérequis local : Ruby 3.3+, Java 17+, puis `bundle install`
# Alternative sans installation : make html-docker
DOCS   := docs
OUT    := build/docs
IMAGE  := asciidoctor/docker-asciidoctor:1.80
OPTS   := -r asciidoctor-diagram --failure-level WARN -D $(OUT) $(DOCS)/index.adoc

.PHONY: html pdf html-docker clean

html:
	bundle exec asciidoctor $(OPTS)

pdf:
	bundle exec asciidoctor-pdf $(OPTS)

html-docker:
	docker run --rm -v $(CURDIR):/documents $(IMAGE) asciidoctor $(OPTS)

clean:
	rm -rf build
