# Data retention and deletion

| Data | Where | Kept for | Deleted by |
|---|---|---|---|
| Drafts, storyboards, characters | User's device (Room) | Until the user deletes them | Projects → Delete, or uninstalling the app |
| Local clips and exports | App-private storage | Until the project is deleted | Project deletion |
| Videos saved to the gallery | Shared `Movies/Clipora` | Owned by the user | The user (gallery) |
| Uploaded photos/selfies/reference images | Server object storage | **7 days after last use** (`CLIPORA_RETENTION_UPLOAD_DAYS`) | Retention purge, or project deletion |
| Generated clips, keyframes, narration, final videos | Server object storage | **30 days after the job finished** (`CLIPORA_RETENTION_OUTPUT_DAYS`) | Retention purge, or project deletion |
| Job metadata (status, cost, prompts) | Server database | Kept for billing/abuse investigation; media references are cleared | — |
| Content reports | Server database | Until reviewed and closed | Moderators |
| Provider copies | Runway | Runway output URLs expire after 24–48 h | Runway |

- **Project deletion** (`DELETE /v1/projects/{id}`): cancels active jobs, deletes all generated media under
  `users/<user>/projects/<project>/`, deletes uploads not used by another live project, and tombstones the
  project.
- The worker runs the retention purge hourly; `python -m clipora.retention` runs it on demand.
- Media is never public: downloads use signed URLs that expire after 15 minutes
  (`CLIPORA_SIGNED_URL_TTL_SECONDS`).
- Database backups (if you add them) must honour the same windows.
