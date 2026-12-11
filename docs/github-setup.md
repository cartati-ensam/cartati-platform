# GitHub organization setup (`cartati-ensam`)

1. Organization (Free plan). Repos **public** so rulesets/branch protection work on Free.
2. Teams: `team-a`, `team-b`, `team-c`. There is **no separate DevOps team**:
   - each team builds and maintains **its own** CI/CD (workflows, Dockerfiles, deployment of its services);
   - the **project manager** (@SoufianeBenseddiq) leads DevOps for the whole project: the shared
     environment, `cartati-platform` (deploy, observability, starter services), and the review of every
     workflow change (CODEOWNERS);
   - each team still names a **DevOps referent** (cahier §6), the contact for its pipeline.
3. Access:
   - each team: **Write** on its own repo
   - each team: **Write** on `cartati-platform` (to open PRs on the contracts and the docs; `main` is protected)
   - each team: **Read** on the other teams' repos
   - project manager: Owner; a second Owner as backup; supervisor: Owner or Read on all
4. Org settings → Member privileges: base permission **Read**, members cannot create repos.
5. Ruleset on `main` for every repo: require PR, 1 approval, require code owner review,
   required status checks (the CI workflows), block force pushes and deletion.
6. `cartati-platform` only: set required approvals to **3** for `contracts/**`
   (CODEOWNERS alone accepts any one listed team), or add a "required reviewers" rule
   on `contracts/**` naming team-a, team-b and team-c.
7. Org secrets (Actions): `DEPLOY_SSH_KEY`, `DEPLOY_HOST`, `DEPLOY_USER`, `JWT_SECRET`.
8. Packages: after the first image push, set each GHCR package visibility and link it to its repo.
9. Install **GitHub for Jira** and connect the org to Jira project `CFL`.
