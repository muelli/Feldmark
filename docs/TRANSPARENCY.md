<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Binary transparency

Feldmark releases are publicly logged and independently verifiable. Adapted from KabelWacht.

**Nothing is published yet.** This describes the set-up from the first release on.

1. **Reproducible builds.** The same tagged source produces a byte-identical APK, so anyone can
   rebuild and compare ([how](REPRODUCIBLE.md)).
2. **Provenance attestations in a public transparency log.** CI records every released APK, the
   checksum file and the self-hosted repository's signed index (`entry.jar`) in the
   [Sigstore](https://www.sigstore.dev/) log (Rekor), bound to the workflow run, commit and
   repository that built it. An artifact that is not in the log was not built by this project's
   CI. Logging the index makes a split view (different users served different repositories)
   detectable.
3. **Published repository in git.** The self-hosted F-Droid repository lives on the
   [`fdroid-repo`](https://github.com/muelli/Feldmark/tree/fdroid-repo) branch. The publish
   workflow rebuilds that branch on every run (it keeps the last 5 stable and 2 `-rc` APKs), so
   the branch itself is **not** append-only; the Sigstore log is the append-only record.

A scheduled [transparency monitor](../.github/workflows/transparency-monitor.yml) re-checks the
live repository daily and opens an issue on any mismatch.

## Verify an APK yourself

With the [GitHub CLI](https://cli.github.com/):

```bash
gh attestation verify feldmark-<versionCode>.apk --repo muelli/Feldmark
```

## Verify the live repository

```bash
scripts/verify-transparency.sh
```

It fetches the live index and latest APK from `https://muelli.github.io/Feldmark/fdroid/repo`,
checks both against the transparency log, compares the index with the `fdroid-repo` branch, and
checks the signing certificate.

## Pin the signing certificate

All published APKs are signed by the certificate in [`signing/app-cert.pem`](../signing/app-cert.pem),
created once by the *Bootstrap signing certificates* workflow. Its SHA-256 digest:

```bash
openssl x509 -in signing/app-cert.pem -outform DER | sha256sum
```

Check it on any APK with `apksigner verify --print-certs <apk>`, or on the device with a verifier
app such as [AppVerifier](https://github.com/soupslurpr/AppVerifier).

## Threat model

| Attack | Caught by |
| --- | --- |
| Modified APK on the web server or CDN | attestation check (monitor or any user) |
| Split view: different index for different users | index attestation |
| Signing key stolen and used outside CI | artifact exists but has no attestation |
| Compromised CI producing a malicious build | not by transparency; rebuild from source and compare (reproducible builds) |
| Malicious source code | none of the above; only source review |
