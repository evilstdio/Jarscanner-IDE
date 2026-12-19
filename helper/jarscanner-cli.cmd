@echo off
rem Jarscanner IDE without a window. Run it without anything else to see what it can do.
"%~dp0..\runtime\bin\java.exe" -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "%~dp0*" org.jarscanner.ide.Cli %*
