# Changelog

## [0.10.0](https://github.com/sunix/diderot/compare/v0.9.0...v0.10.0) (2026-12-18)


### Features

* **demo:** add hello-diderot scripted live demo with demo-magic ([9b74161](https://github.com/sunix/diderot/commit/9b7416137ab24520df578e587f502bb6adf6f1a9))
* **demo:** set the presenter's git identity in the demo repository, off screen ([1b3d1ae](https://github.com/sunix/diderot/commit/1b3d1ae143dc3ea9defd8a83468b91685e776da7))


### Bug Fixes

* **demo:** /making-of in the prompt, and let diderot ask before trusting the signer ([145259e](https://github.com/sunix/diderot/commit/145259edb881088b2f4f9e05950adcc4464f800e))
* **demo:** ask diderot whether it has install &lt;source&gt;, read one version line, keep the bat fallback ([3d604de](https://github.com/sunix/diderot/commit/3d604de86c4d8eca8e3176769572d84ca316d32c))
* **oci:** extract skill layers ourselves, refusing to write through symlinks ([#94](https://github.com/sunix/diderot/issues/94)) ([bdf655a](https://github.com/sunix/diderot/commit/bdf655ac839b2a5c988216868506f9530c11db40))


### Documentation

* **making-of:** part 17, rehearsing the demo ([5a0dec0](https://github.com/sunix/diderot/commit/5a0dec0b18ab150d9051785974c96920a82f13a0))
* **making-of:** part 17, why the demo uses a fork of demo-magic ([1b8b26d](https://github.com/sunix/diderot/commit/1b8b26dd3a16af9619914e5e178784fb15ea6e5f))
* **readme:** a quick start from the demo, and a roadmap from the issues ([#91](https://github.com/sunix/diderot/issues/91)) ([8f5125c](https://github.com/sunix/diderot/commit/8f5125c52ee38fa5a2a687d9d5056272053d86f6))

## [0.9.0](https://github.com/sunix/diderot/compare/v0.8.0...v0.9.0) (2026-12-06)


### Features

* each installation records how it was installed, and diderot says when to upgrade ([2ff983c](https://github.com/sunix/diderot/commit/2ff983c0cb1d50da23968a4cfc82f41ddb02e1b1)), closes [#79](https://github.com/sunix/diderot/issues/79) [#35](https://github.com/sunix/diderot/issues/35)
* **install:** install &lt;source&gt; adds the skill, then installs only that one ([c09a0c9](https://github.com/sunix/diderot/commit/c09a0c9ea69c8243ca8a285c512b885bc798929e)), closes [#80](https://github.com/sunix/diderot/issues/80)


### Documentation

* **making-of:** part 15, install what I name ([623f9b8](https://github.com/sunix/diderot/commit/623f9b807b64e745625f1c6710009db1b2cdb368))
* **making-of:** part 16, how was I installed? ([201fd20](https://github.com/sunix/diderot/commit/201fd202ff852cfef831765c95633228c0ae5cd7))
* **making-of:** part 16, what native-smoke proved ([b4a158d](https://github.com/sunix/diderot/commit/b4a158d82930a91f7eeeee4321b328c1c0ff0692))
* **readme:** put Install first, right after the intro ([24714aa](https://github.com/sunix/diderot/commit/24714aaeab214106dd34bea8628d1e8921de761b)), closes [#78](https://github.com/sunix/diderot/issues/78)

## [0.8.0](https://github.com/sunix/diderot/compare/v0.7.0...v0.8.0) (2026-12-04)


### Features

* **status:** show what is declared, locked and installed, and say when to install ([f023ee3](https://github.com/sunix/diderot/commit/f023ee32a568468d3ad1b0ece267acbd0d4b58b2))


### Documentation

* **making-of:** part fourteen, three places a version lives ([e4d9b7c](https://github.com/sunix/diderot/commit/e4d9b7c73a6acd7f8043639ec3cbb37c8fcd9054))

## [0.7.0](https://github.com/sunix/diderot/compare/v0.6.0...v0.7.0) (2026-12-03)


### Features

* **show:** what a declared skill is, offline, and what is newer with --remote ([9c359a0](https://github.com/sunix/diderot/commit/9c359a0924e057f1d5427baee1e6079c2b00504b))
* **status:** say which version of each skill is installed, and --json ([34d9674](https://github.com/sunix/diderot/commit/34d9674cb0a1a88f68a699ed2d4ebe2199b61d31))


### Documentation

* **making-of:** part thirteen, the fixture changed rather than grew ([33723f9](https://github.com/sunix/diderot/commit/33723f9586458c611098eef7f2895415dc0044e5))
* **making-of:** part thirteen, which version is installed and what it is ([d36e188](https://github.com/sunix/diderot/commit/d36e1881ad2caf5e0d4df8fe187eba1b99e5a3a1))
* status shows the installed version, and show tells what a skill is ([78603c1](https://github.com/sunix/diderot/commit/78603c11b16a5ebfade4846e6e8d94a89ae5fead))

## [0.6.0](https://github.com/sunix/diderot/compare/v0.5.0...v0.6.0) (2026-12-03)


### Features

* global skill catalogs, search, and add by name ([#68](https://github.com/sunix/diderot/issues/68)) ([ffd459c](https://github.com/sunix/diderot/commit/ffd459c5d9fd4990a62201d46351bd715793d900))
* **signing:** ask before trusting a signer the project has not trusted yet ([#65](https://github.com/sunix/diderot/issues/65)) ([fe224a1](https://github.com/sunix/diderot/commit/fe224a1526333811efd44b0c6ec456a07beeefa0))


### Bug Fixes

* no-terminal wording names agents, not CI; full refusal in update's test ([#67](https://github.com/sunix/diderot/issues/67)) ([7113006](https://github.com/sunix/diderot/commit/7113006ad9305bc635a348cbc23a85e2856d30dc))


### Documentation

* **making-of:** part ten, the first real signature ([#52](https://github.com/sunix/diderot/issues/52)) ([dc38f19](https://github.com/sunix/diderot/commit/dc38f191c92c5d76911313215a2b1b7b91a4ebb1))

## [0.5.0](https://github.com/sunix/diderot/compare/v0.4.3...v0.5.0) (2026-10-28)


### Features

* **add:** offer to pin the signer, which was the point of add ([#59](https://github.com/sunix/diderot/issues/59)) ([b25140f](https://github.com/sunix/diderot/commit/b25140f11b1a624138144d3a7a35fa79d9c86ad9))
* **add:** pin the signer by default, instead of asking ([#61](https://github.com/sunix/diderot/issues/61)) ([6c92956](https://github.com/sunix/diderot/commit/6c929568232aca593aa2edb1b8a4c8d3351e61f1))

## [0.4.3](https://github.com/sunix/diderot/compare/v0.4.2...v0.4.3) (2026-10-26)


### Bug Fixes

* **release:** build the Linux binaries against glibc 2.28 ([#54](https://github.com/sunix/diderot/issues/54)) ([941ab49](https://github.com/sunix/diderot/commit/941ab49847054b751fd545f378d2cbff3517ae99))

## [0.4.2](https://github.com/sunix/diderot/compare/v0.4.1...v0.4.2) (2026-10-25)


### Bug Fixes

* **native:** register the sigstore clients, and sign for real on a branch ([#50](https://github.com/sunix/diderot/issues/50)) ([6fd5fc0](https://github.com/sunix/diderot/commit/6fd5fc0c1840af6c483f240acad17c833f43b6b1))

## [0.4.1](https://github.com/sunix/diderot/compare/v0.4.0...v0.4.1) (2026-10-24)


### Bug Fixes

* **native:** ship sigstore's trust roots inside the binary ([#47](https://github.com/sunix/diderot/issues/47)) ([1d348de](https://github.com/sunix/diderot/commit/1d348dec10a49baac03967b7330fb8f51d3b432f))

## [0.4.0](https://github.com/sunix/diderot/compare/v0.3.0...v0.4.0) (2026-10-24)


### Features

* sign the content, carry the signature with it, and verify who signed ([#42](https://github.com/sunix/diderot/issues/42)) ([2373076](https://github.com/sunix/diderot/commit/2373076416cc4c6a8555d4c3cf75717ca3d60831))
* signing, step one — the sigstore boundary and the native-image question ([#38](https://github.com/sunix/diderot/issues/38)) ([da445b8](https://github.com/sunix/diderot/commit/da445b8d8563362d8792be33014bd476a98cccd3))

## [0.3.0](https://github.com/sunix/diderot/compare/v0.2.0...v0.3.0) (2026-08-27)


### Features

* add `diderot add` and `diderot remove` ([#34](https://github.com/sunix/diderot/issues/34)) ([2729967](https://github.com/sunix/diderot/commit/2729967b028d360dfb911d9ca7f0719477c00fb7))


### Documentation

* correct chapter five's open section, and what it was run against ([#28](https://github.com/sunix/diderot/issues/28)) ([16379c5](https://github.com/sunix/diderot/commit/16379c5bed22dfd486bc6a3ee7a20aa6295950e6))

## [0.2.0](https://github.com/sunix/diderot/compare/v0.1.0...v0.2.0) (2026-08-25)


### Features

* **oci:** resolve semver ranges over registry tags ([#26](https://github.com/sunix/diderot/issues/26)) ([73ecc53](https://github.com/sunix/diderot/commit/73ecc53b6c7e66c0e7c8fbde2e63e9743f8e40e1))


### Bug Fixes

* **ci:** replace the retired macos-13 runner with macos-15-intel ([#15](https://github.com/sunix/diderot/issues/15)) ([d84c36e](https://github.com/sunix/diderot/commit/d84c36e705f0a1ea85fafc3e0b5ee59523d62ff4))


### Documentation

* add chapter four, releasing the skills for real ([#22](https://github.com/sunix/diderot/issues/22)) ([947517e](https://github.com/sunix/diderot/commit/947517e6af25cade69d2ea06d60681f831a73b06))
* reader-first prose across the making-of chapters ([#18](https://github.com/sunix/diderot/issues/18)) ([bfe1dd8](https://github.com/sunix/diderot/commit/bfe1dd88ade6d2dd66ad233de4a8198514615722))
* v0.1.0 shipped — the release, its two remaining traps, and real proof ([#16](https://github.com/sunix/diderot/issues/16)) ([58c49f8](https://github.com/sunix/diderot/commit/58c49f85fe18a9e2f2de61df579f390666164442))

## 0.1.0 (2026-08-24)


### Features

* git-source resolver, content-digest lockfile, install and status (M1) ([#2](https://github.com/sunix/diderot/issues/2)) ([bc6c2fc](https://github.com/sunix/diderot/commit/bc6c2fc7354f9538c29c3ef8bbe470b09a2aa099))
* native binaries, one-line installer and JBang catalog (M3) ([#9](https://github.com/sunix/diderot/issues/9)) ([e012c66](https://github.com/sunix/diderot/commit/e012c66f72ed458694c8479936d03acc5e33fd36))
* OCI registry backend — push skills as OCI artifacts, digest-pinned oci:// sources (M2) ([#5](https://github.com/sunix/diderot/issues/5)) ([f9e6998](https://github.com/sunix/diderot/commit/f9e69982cd98416368506bb6dcdd9220e5ca3937))
* Quarkus picocli walking skeleton with Helm-style command surface ([69db08a](https://github.com/sunix/diderot/commit/69db08a48756561c25327607fd630cb920a63a09))


### Documentation

* close chapter 2 with a real CI push and a cross-repo install ([#8](https://github.com/sunix/diderot/issues/8)) ([97ba147](https://github.com/sunix/diderot/commit/97ba1474f5d207f06548c48fe18eb7de61df431f))
* document how to cut a release, including the traps ([#12](https://github.com/sunix/diderot/issues/12)) ([ea7ec40](https://github.com/sunix/diderot/commit/ea7ec4047a9bd9b2e07395102ede7bf3c2597647))
* **making-of:** ground the Java choice in the author's actual background ([#3](https://github.com/sunix/diderot/issues/3)) ([4a92ec2](https://github.com/sunix/diderot/commit/4a92ec23713e783b260812138db2a834e32b9b53))
* record the release saga in the packaging chapter ([#13](https://github.com/sunix/diderot/issues/13)) ([710845a](https://github.com/sunix/diderot/commit/710845a8d945f10cc5d93dda8576d8b06dd04982))
