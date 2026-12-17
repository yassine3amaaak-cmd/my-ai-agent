# My AI Agent Android

Native Kotlin + Jetpack Compose client for the FastAPI agent.

## GitHub Actions

The workflow at `../.github/workflows/build-apk.yml` builds `app-debug.apk` and uploads it as an Artifact. Add these repository secrets before running it:

- `SUPABASE_URL`
- `SUPABASE_KEY` (publishable/anon key only)
- `AGENT_SERVER_URL` (the HTTPS URL of the FastAPI server)

No service-role key belongs in Android.

## Local secrets

Create `local.properties` (never commit it):

```properties
SUPABASE_URL=https://your-project.supabase.co
SUPABASE_KEY=your-publishable-key
AGENT_SERVER_URL=https://your-agent.example.com
```

## Installation behavior

The foreground service downloads only a URL supplied by the trusted backend. It writes into the app-private directory, posts a notification, and opens Android's official package installer through `FileProvider`. Android may still require the user to enable installation from this source and confirm the installation. There is no silent installation.
