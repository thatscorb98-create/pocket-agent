# Google sign-in setup checklist

Rook uses one installed-app OAuth client for Gmail, Calendar and Google Drive.

1. Open Google Cloud Console and create or pick a project.
2. APIs & Services > Library: enable Gmail API, Google Calendar API and Google Drive API.
3. OAuth consent screen: choose External. Add your Google account as a test user.
4. Turn on 2-step verification for your Google account. Google blocks the OAuth client for com.corbin.pocketagent until 2-step is on.
5. Credentials > Create credentials > OAuth client ID > Desktop app. Copy the client ID and client secret into Rook under Settings > Google sign-in.
6. Android client (for the installed app package check): package name com.corbin.pocketagent, signing certificate SHA-256 dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9.
7. Return to Tools > Connectors and tap Connect Google once. The consent asks for mail read/send/draft, Calendar events and Drive together. The signed-in email is shown once at the top and used by Mail, Calendar and Drive.
8. If a permission is added later, tap Reconnect; Rook asks only for the missing scope.

Desktop: the Windows app in this repo has no Google sign-in code in piece 18, so desktop was left unchanged.

Live Google sign-in proof waits on Corbin turning on 2-step verification and adding the client.
