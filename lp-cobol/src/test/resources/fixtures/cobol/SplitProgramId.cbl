      ******************************************************************
      * Split PROGRAM-ID: the name sits on its own continuation line.
      * CardDemo writes its programs exactly like this.
      ******************************************************************
       IDENTIFICATION DIVISION.
       PROGRAM-ID.
           SPLITPGM.
       DATA DIVISION.
       WORKING-STORAGE SECTION.
       01  WS-COUNTER PIC 9(4).
       PROCEDURE DIVISION.
       MAIN-PARA.
           MOVE 1 TO WS-COUNTER.
           GOBACK.
