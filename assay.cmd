@echo off
setlocal
pushd "%~dp0"
where java >nul 2>nul
if errorlevel 1 (
  echo Java 17 or newer is required. Install a JDK, then open this launcher again.
  if "%~1"=="" pause
  popd
  exit /b 1
)
set "ASSAY_SPEC="
for /f "tokens=3" %%v in ('java -XshowSettings:properties -version 2^>^&1 ^| findstr /C:"java.specification.version"') do set "ASSAY_SPEC=%%v"
if not defined ASSAY_SPEC goto wrong_java
if "%ASSAY_SPEC:~0,2%"=="1." goto wrong_java
rem Java 9..16 report one digit; 17 and newer report two digits.
if "%ASSAY_SPEC:~1%"=="" goto wrong_java
if "%ASSAY_SPEC%" LSS "17" goto wrong_java
set "ASSAY_JAVA_OPTS=-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"
rem Match the JVM's UTF-8 output with a UTF-8 console code page.
chcp 65001 >nul
set "ASSAY_JAR=assay.jar"
if not exist "%ASSAY_JAR%" if exist "app\target\assay.jar" set "ASSAY_JAR=app\target\assay.jar"
if not exist "%ASSAY_JAR%" (
  where mvn >nul 2>nul
  if errorlevel 1 (
    echo This source checkout needs Maven. Add Maven to PATH, then try again.
    if "%~1"=="" pause
    popd
    exit /b 1
  )
  echo Building Assay...
  call mvn -q -DskipTests package
  if errorlevel 1 (
    if "%~1"=="" pause
    popd
    exit /b 1
  )
  set "ASSAY_JAR=app\target\assay.jar"
)
if not "%~1"=="" goto run
java %ASSAY_JAVA_OPTS% -jar "%ASSAY_JAR%" demo
set "ASSAY_EXIT=%errorlevel%"
popd
exit /b %ASSAY_EXIT%

:run
java %ASSAY_JAVA_OPTS% -jar "%ASSAY_JAR%" %*
set "ASSAY_EXIT=%errorlevel%"
popd
exit /b %ASSAY_EXIT%

:wrong_java
echo Java 17 or newer is required. Install a JDK, then open this launcher again.
if "%~1"=="" pause
popd
exit /b 1
