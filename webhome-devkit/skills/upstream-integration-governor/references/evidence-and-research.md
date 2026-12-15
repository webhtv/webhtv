# Evidence and Research Standard

Use for upstream merge candidates and material player/dependency requirements when an unresolved claim affects adoption, design, grouping, validation, or rollback.

## 1. Decision-Shaped Question & Stop Conditions

- State one decision-shaped question, the hypothesis, counter-hypothesis, and what evidence distinguishes them (do not browse "everything about" a commit).
- Use at most 3 query reformulations per question; normally stop after 5 applicable primary sources + 2 independent corroborations, or earlier once primary code/docs and local evidence agree.
- If required sources are unreachable (use configured proxy when needed) or need a sample/device/user decision, record an explicit gate instead of speculating.

## 2. Evidence Grades

| Grade | Source | Use |
| --- | --- | --- |
| A | Spec/platform docs; exact upstream/local source & tests; reproducible WebHTV experiment with raw data | Establish behavior, contract, compatibility, or measured result |
| B | Maintainer commit/PR/issue explanation, code-linked release note, mature related-project code | Explain intent, constraints, and tradeoffs |
| C | Reproducible third-party benchmark/report or corroborated technical post | Expand device/input coverage and edge cases |
| D | Single blog/forum/anecdote without reproducible data | Lead for verification only |
| E | Unsupported claim, commit title alone, or "newer is better" | Never use as decision basis |

High-risk native, concurrency, security, ABI, or performance stages require at least one Grade A source plus independent code/test or reproducible evidence; otherwise mark experimental or blocked.

## 3. Risk-Driven Search Layers

1. **Exact code & history:** inspect full diff, parents, merge/revert/force-push status (compare patch-id/tree when rewritten), tests, build reachability, and local callers/fixes.
2. **Primary project evidence:** PRs, issues, release notes, maintainer discussions, follow-up fixes/reverts across coupled repos (FFmpeg, Media3, mpv, libplacebo, JNI, App).
3. **Platform, standards & supply chain:** Android/codec/graphics/audio/network docs, pinned provenance, licenses, CVE/fuzz history, and workload-matched papers when algorithmic/concurrency/rendering claims matter.
4. **Field evidence:** device-specific bug reports and mature downstream projects; verify anecdotes before changing production behavior.

## 4. Comparing Alternatives & Performance Evidence

- Always compare `no change`, unmodified upstream, and a narrow WebHTV-adapted design across: correctness, preserved contracts, failure isolation/diagnostics, lifecycle/concurrency/memory, performance/power/quality, malformed-input security, ABI/linker namespace safety, provenance/license, maintainability, and rollback.
- Performance claims require: defined metric & pre-set acceptance threshold, baseline/candidate commits + artifact hashes, identical device/OS/settings/sample, warm-up + >=3 comparable runs when noisy, median/percentile + spread (not best run), raw logs, and quality/sync/fallback verification.

## 5. Evidence Record Template

Keep a per-stage evidence table (`claim | source | grade | WebHTV applicability | decision impact`) and label inferences distinctly from sourced facts:

```markdown
### Evidence: <claim/question>
- Source type/grade / URL or path / Accessed or commit:
- Supported claim & code location:
- Applicability to WebHTV & caveats:
- Decision impact:
```
