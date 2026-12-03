FROM eclipse-temurin:17-jdk-jammy

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    PATH=/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:${PATH}

# The checksum is published in Google's Android SDK repository metadata.
ARG COMMAND_LINE_TOOLS=commandlinetools-linux-17093898_latest.zip
ARG COMMAND_LINE_TOOLS_SHA1=004febf4fc1c08a429c3a8bb9811ce5b48c69652

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl unzip \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p "${ANDROID_HOME}/cmdline-tools" /home/gradle/.gradle \
    && chown -R 1000:1000 /home/gradle \
    && curl --fail --location --retry 3 "https://dl.google.com/android/repository/${COMMAND_LINE_TOOLS}" -o /tmp/cmdline-tools.zip \
    && echo "${COMMAND_LINE_TOOLS_SHA1}  /tmp/cmdline-tools.zip" | sha1sum -c - \
    && unzip -q /tmp/cmdline-tools.zip -d "${ANDROID_HOME}/cmdline-tools" \
    && mv "${ANDROID_HOME}/cmdline-tools/cmdline-tools" "${ANDROID_HOME}/cmdline-tools/latest" \
    && rm /tmp/cmdline-tools.zip

# The shell reports sdkmanager's exit status, even if yes receives SIGPIPE.
RUN yes | sdkmanager --licenses > /dev/null
RUN sdkmanager --install "platform-tools" "platforms;android-37.0" "platforms;android-37.1" "platforms;android-36.1" "build-tools;37.0.0"
# Android CLI currently extracts executable tools as root-only (mode 744).
RUN find "${ANDROID_HOME}" -type f -perm /111 ! -perm -a=x -exec chmod a+rx {} +

WORKDIR /workspace/android
