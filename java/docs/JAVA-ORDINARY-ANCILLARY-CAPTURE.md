# ordinary ancillary capture

The prepared ordinary save for two or three dirty timer, random-sequence and stopwatch files takes an immutable cut before staging. Capture reads existing sources and encodes the selected files, but does not create temporary files, append a journal frame, alter a bank's saved image or acknowledge a generation. The normal periodic entry point captures and immediately publishes. A delayed cut also checks the journal, tick, owner and original file images before doing I/O.

Publication preserves the existing group order and journal protocol. Each selected file receives a one-use receipt for its own prepared bytes: replacement accepted, or exact durable image retained for retry. A receipt for an older generation does not clear a younger dirty bank, even if a later mutation encodes to the same bytes. The existing scalar path can then publish the younger cut.

The focused test runs both a healthy and an initially refused physical replacement, checks that mutation of returned bytes does not mutate the cut, and reopens the final files cold. It also exercises the existing two- and three-file periodic entry points. See [captured test output](evidence/ordinary-ancillary-capture.txt) and [the group fixture and journal details](JAVA-STOCK-ORDINARY-ANCILLARY-READY.md).

This concerns only the journaled ordinary ready group and its existing scalar retry path. It does not change native full-save order, add other saved-data families, implement a whole-server capture, or demonstrate a runtime speedup.
