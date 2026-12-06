/*
 * Send an alert from C with libcurl.
 *
 * Build:  cc send.c -lcurl -o send
 * Run:    NTFY_TOPIC=12345678901234567890 ./send
 *
 * The message body is the JSON envelope; ntfy stores it and the app parses it.
 * The topic is a secret, so it comes from the environment, not the source.
 */
#include <curl/curl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

int main(void) {
    const char *topic = getenv("NTFY_TOPIC");
    const char *server = getenv("NTFY_SERVER");
    if (server == NULL || server[0] == '\0') server = "https://ntfy.sh";
    if (topic == NULL || topic[0] == '\0') {
        fprintf(stderr, "Set NTFY_TOPIC to the line number shown in the app.\n");
        return 2;
    }

    char url[512];
    snprintf(url, sizeof url, "%s/%s", server, topic);

    const char *body =
        "{"
        "\"v\":2,"
        "\"type\":\"alert\","
        "\"title\":\"Compile finished\","
        "\"message\":\"The firmware build is ready.\","
        "\"source\":\"c-tool\","
        "\"priority\":3,"
        "\"tags\":[\"build\"],"
        "\"id\":\"c-build-1\""
        "}";

    if (curl_global_init(CURL_GLOBAL_DEFAULT) != CURLE_OK) return 1;
    CURL *curl = curl_easy_init();
    if (!curl) {
        curl_global_cleanup();
        return 1;
    }

    struct curl_slist *headers = NULL;
    headers = curl_slist_append(headers, "Content-Type: application/json");

    curl_easy_setopt(curl, CURLOPT_URL, url);
    curl_easy_setopt(curl, CURLOPT_POSTFIELDS, body);
    curl_easy_setopt(curl, CURLOPT_HTTPHEADER, headers);
    curl_easy_setopt(curl, CURLOPT_CONNECTTIMEOUT, 10L);
    curl_easy_setopt(curl, CURLOPT_TIMEOUT, 20L);
    curl_easy_setopt(curl, CURLOPT_USERAGENT, "ntfy-phone-example/2.4");

    CURLcode result = curl_easy_perform(curl);
    long status = 0;
    curl_easy_getinfo(curl, CURLINFO_RESPONSE_CODE, &status);

    curl_slist_free_all(headers);
    curl_easy_cleanup(curl);
    curl_global_cleanup();

    if (result != CURLE_OK) {
        fprintf(stderr, "send failed: %s\n", curl_easy_strerror(result));
        return 1;
    }
    if (status < 200 || status >= 300) {
        fprintf(stderr, "server answered HTTP %ld\n", status);
        return 1;
    }
    printf("sent\n");
    return 0;
}
