      *
      * Regression fixture: an 88-level VALUES clause that wraps onto a line
      * beginning with "1 THROUGH n" must not be read as a level-01 record
      * named THROUGH (the wrapped line is a continuation, not a new statement).
      *
       IDENTIFICATION DIVISION.
       PROGRAM-ID. THROUGHTEST.
       DATA DIVISION.
       WORKING-STORAGE SECTION.
       01  WS-RECORD.
          10 WS-DATE PIC X(8).
             88 WS-VALID VALUES
                1 THROUGH 12.
       PROCEDURE DIVISION.
       MAIN.
          END PROGRAM THROUGHTEST.
