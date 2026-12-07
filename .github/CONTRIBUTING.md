# Contributing to DentistDSS Microservices

Thank you for your interest. Before you start larger work, open an issue to
discuss it.

This project has no open-source license; see the README.

## Development

- Prerequisites: JDK 25 and Docker.
- Before you open a pull request, run `./mvnw --batch-mode verify -Pprod`. It must pass.
- Work on a branch and open a pull request against `main`.
- `main` is protected:
  - these checks must pass: Maven verify, Validate deployment contract and Analyze Java;
  - the branch must be up to date with `main`;
  - review conversations must be resolved.
- Pull requests are squash-merged.
- Use Conventional Commits for titles: `feat:`, `fix:`, `docs:`, `chore:`,
  `ci:` and so on.
- Add or update tests for every change in behaviour.

## Never commit

This repository is public. CI rejects several of these:

- secrets, keys, keystores, `.env` and kubeconfig files;
- private network addresses, host names or local paths;
- coding-agent plans, specs and local agent state;
- personal data: real patient or user data, personal email addresses and
  per-file author tags (Git already records authorship).

Test data must be invented. Use `example.com` addresses and RFC 5737 IPs.

Configure Git to use your GitHub-provided `noreply` email address, so your
personal address does not appear in commits.
