SHELL := /bin/zsh

HOMEBREW_JDK21 := /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
ifeq ($(JAVA_HOME),)
  ifneq ($(wildcard $(HOMEBREW_JDK21)),)
    export JAVA_HOME := $(HOMEBREW_JDK21)
    export PATH := $(JAVA_HOME)/bin:$(PATH)
  endif
endif

JAR_PATH := target/bond-pricing-engine-1.0.0.jar
EVAL_DATA := data/sample-evaluation.json

.PHONY: run test build serve docker-run clean

run: build
	java -jar $(JAR_PATH) --eval=$(EVAL_DATA)

test:
	mvn -B -ntp test

build:
	mvn -B -ntp package

serve: build
	java -jar $(JAR_PATH)

docker-run:
	docker build -t yubi-bond-pricing:1.0.0 .
	docker run --rm yubi-bond-pricing:1.0.0

clean:
	mvn -B clean
