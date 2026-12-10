# Reviewer assignment algorithm

1. Load the request's required skills and team.
2. Consider active, available developers in that team.
3. Count active assignments and exclude developers at or above `max_reviews`.
4. Compute signals on a 0–100 scale: required skill coverage, remaining capacity percentage, expertise normalized against five levels, and a current historical signal.
5. Combine signals: `score = 0.40 × skills + 0.25 × capacity + 0.20 × expertise + 0.15 × history`.
6. Sort highest score first. Return score components and a short reason.

Historical performance is currently a proxy based on completed assignment count, not a completion-time or SLA quality metric. Weights are currently constants. Simulation picks the highest-ranked reviewer with projected capacity for each selected PR, increments only the in-memory projected count, and returns chosen/unassigned PR IDs. It does not change database rows.

For production, weights should be managed as validated policy configuration and the historical signal should use statistically meaningful quality and turnaround measures.
