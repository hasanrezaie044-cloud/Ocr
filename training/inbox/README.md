# training/inbox

Datasets uploaded from the app land here, one file per dataset, named after the
zip's own SHA-256:

```
training/inbox/<first-32-hex-of-sha256>.zip
```

That name *is* the deduplication: uploading the same dataset twice cannot create a
second file, so it cannot trigger a second training run. The app writes the file
through the GitHub Contents API and then dispatches `.github/workflows/ocr-train.yml`
with the path and the digest.

Nothing here is deleted automatically. A dataset is the user's ground truth; this
repository is only its courier to the trainer.
