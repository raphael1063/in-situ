# In Situ Desk (web, desktop Chrome)

The computer side of In Situ.

1. **Prepare site guide (before fieldwork, cloud).** Add 2–6 reference photos per find type (and up to 3 photos with no
   find). After you confirm, Firebase AI Logic (`ONLY_IN_CLOUD`, gemini-3.5-flash-lite) writes how these finds look at
   this site. Edit, approve, download `guide.json`, import it on the phone (Guide & settings → Import guide.json).
   Gemini Nano on the phone then uses it offline for every photo.
2. **Review field photos (after fieldwork, local).** Open the zip the phone exports (Register → Export: photos,
   register.csv, records.json, guide.json). Nothing is uploaded. Work through "Needs review", add notes, mark reviewed,
   download the reviewed register.
3. **Recheck one photo on this computer (hybrid).** `PREFER_ON_DEVICE` (Gemini Nano in Chrome first, cloud otherwise)
   when the site allowed cloud checks, `ONLY_ON_DEVICE` when it did not. The source of each answer is shown.

```bash
cp .env.example .env.local   # Firebase web config + App Check (debug token for local development)
npm install
npm run dev
```
