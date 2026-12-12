            # Live document detection on the user's own frames

            Measured by `LiveSceneTest` on the three stills in `samples/live-scene-*.jpg`
            (a screen recording of the phone held over this form on a carpet, in a
            metal holder, and on a white floor). "grey" is the existing cascade;
            "colour" is the same cascade on the saturation mask, which is the
            fallback that runs when the grey path finds nothing.

            | frame | size | grey quad | colour mask share | colour quad |
            |---|---|---|---|---|
            | live-scene-05s.ppm | 720x1135 | — | 39.0% | — |
| live-scene-10s.ppm | 720x1135 | — | 38.9% | — |
| live-scene-14s.ppm | 720x1135 | — | 35.7% | (0,10) (718,10) (718,882) (0,882) |