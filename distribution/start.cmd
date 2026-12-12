@echo off
setlocal
set "HERE=%~dp0"
if not defined JAVA_OPTS set "JAVA_OPTS=-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 --add-modules jdk.incubator.vector"
if not defined SERVER_PORT set "SERVER_PORT=7007"
set "PRJXP_HUB_ENABLED=true"
echo prjxp hub: http://localhost:%SERVER_PORT%/prjxp/
java %JAVA_OPTS% -jar "%HERE%prjxp-hub.jar" --prjxp.ui.dist-dir="%HERE%frontend/browser" --server.port=%SERVER_PORT% %*
