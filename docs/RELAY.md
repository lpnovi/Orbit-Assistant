# Updating the private relay

The relay in `server/` is optional and is not part of the APK. Installing a new Orbit version never
updates it: whoever runs a relay has to redeploy it. If you do not use a private relay, nothing here
applies to you.

## What changed with 0.8.6.0-beta.1

| Before | After redeploying |
| --- | --- |
| A model the relay did not know was silently answered by GPT-6 Luna | Refused with an HTTP 400 that names the model |
| An unknown strength silently became Low | Refused with an HTTP 400 |
| Answers stopped at 1,400 output tokens, including reasoning | 32,000, adjustable |
| An unfinished answer failed as unreadable text | Reported as stopped before finishing, with the reason |

The relay also accepts GPT-6.1 Terra, GPT-6.2 Sol, GPT-6.2 Astra and GPT-6.3 Astra. Orbit's own relay
picker still offers only GPT-6 Luna and GPT-6.1 Sol, because an older relay would silently substitute
anything else.

An old relay keeps working with the new Orbit, and a new relay with an older Orbit. Until it is
redeployed, the old limits and the silent substitution stay.

## Redeploying

Replace the running copy with the current `server/` folder and restart it. With Docker:

```
docker build -t orbit-relay server
docker stop orbit-relay && docker rm orbit-relay
docker run -d --name orbit-relay -p 8787:8787 --env-file <your existing env file> orbit-relay
```

Keep the same environment as before. `OPENAI_API_KEY` is required, and `ORBIT_RELAY_TOKEN` must match
the token saved in Orbit. Never commit either one. `requirements.txt` did not change.

`ORBIT_MAX_OUTPUT_TOKENS` is new and optional (default `32000`). It is a ceiling, not a target, but
longer answers do cost more on the relay's OpenAI key. Orbit now waits up to 240 seconds for a relay
answer, so a reverse proxy in front of the relay needs a timeout at least that long.

## Checking it

1. `GET /health` returns `{"status":"ok","service":"orbit-relay"}`. An old relay answers the same, so
   this only shows that it is running.
2. A request for a model that does not exist must be refused. An old relay answers it instead:

```
curl -i https://<your relay>/assistant -H "Authorization: Bearer <relay token>" \
  -H "Content-Type: application/json" -d '{"prompt":"hi","model":"not-a-model"}'
```
