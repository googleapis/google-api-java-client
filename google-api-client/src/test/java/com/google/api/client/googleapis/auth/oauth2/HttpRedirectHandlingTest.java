/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.google.api.client.googleapis.auth.oauth2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;

import com.google.api.client.googleapis.batch.BatchCallback;
import com.google.api.client.googleapis.batch.BatchRequest;
import com.google.api.client.googleapis.compute.ComputeCredential;
import com.google.api.client.googleapis.media.MediaHttpDownloader;
import com.google.api.client.googleapis.media.MediaHttpUploader;
import com.google.api.client.googleapis.services.AbstractGoogleClient;
import com.google.api.client.http.ByteArrayContent;
import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.HttpHeaders;
import com.google.api.client.http.HttpRequest;
import com.google.api.client.http.HttpRequestInitializer;
import com.google.api.client.http.HttpResponse;
import com.google.api.client.http.HttpResponseException;
import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.http.LowLevelHttpResponse;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class HttpRedirectHandlingTest {

  private static final String ORIGIN_ROOT = "https://origin.example/";
  private static final String REDIRECT_TARGET = "https://target.example/redirected";

  private static final class RedirectingTransport extends MockHttpTransport {
    final List<String> requestedUrls = new ArrayList<String>();
    private final int redirectStatus;

    RedirectingTransport(int redirectStatus) {
      this.redirectStatus = redirectStatus;
    }

    @Override
    public LowLevelHttpRequest buildRequest(String method, final String url) {
      requestedUrls.add(url);
      return new MockLowLevelHttpRequest(url) {
        @Override
        public LowLevelHttpResponse execute() {
          MockLowLevelHttpResponse response = new MockLowLevelHttpResponse();
          if (REDIRECT_TARGET.equals(url)) {
            response.setStatusCode(200);
            response.setContentType("application/json");
            response.setContent("{}");
          } else {
            response.setStatusCode(redirectStatus);
            response.addHeader("Location", REDIRECT_TARGET);
          }
          return response;
        }
      };
    }
  }

  private static final class TestGoogleClient extends AbstractGoogleClient {
    TestGoogleClient(Builder builder) {
      super(builder);
    }

    static final class Builder extends AbstractGoogleClient.Builder {
      Builder(HttpTransport transport, HttpRequestInitializer httpRequestInitializer) {
        super(transport, ORIGIN_ROOT, "v1/", null, httpRequestInitializer);
        setApplicationName("test-app");
      }

      @Override
      public TestGoogleClient build() {
        return new TestGoogleClient(this);
      }
    }
  }

  @Test
  public void abstractGoogleClient_getDoesNotFollowRedirectsByDefault() throws IOException {
    RedirectingTransport transport = new RedirectingTransport(302);
    TestGoogleClient client = new TestGoogleClient.Builder(transport, null).build();
    String url = ORIGIN_ROOT + "v1/item";

    try {
      client.getRequestFactory().buildGetRequest(new GenericUrl(url)).execute();
      fail("Expected HttpResponseException");
    } catch (HttpResponseException expected) {
      assertEquals(302, expected.getStatusCode());
    }
    assertEquals(Collections.singletonList(url), transport.requestedUrls);
  }

  @Test
  public void abstractGoogleClient_postDoesNotFollowRedirectsByDefault() throws IOException {
    RedirectingTransport transport = new RedirectingTransport(307);
    TestGoogleClient client = new TestGoogleClient.Builder(transport, null).build();
    String url = ORIGIN_ROOT + "v1/item";

    try {
      client
          .getRequestFactory()
          .buildPostRequest(
              new GenericUrl(url), ByteArrayContent.fromString("application/json", "{}"))
          .execute();
      fail("Expected HttpResponseException");
    } catch (HttpResponseException expected) {
      assertEquals(307, expected.getStatusCode());
    }
    assertEquals(Collections.singletonList(url), transport.requestedUrls);
  }

  @Test
  public void abstractGoogleClient_allowsExplicitRedirectOptInViaInitializer() throws IOException {
    RedirectingTransport transport = new RedirectingTransport(302);
    HttpRequestInitializer optIn =
        new HttpRequestInitializer() {
          @Override
          public void initialize(HttpRequest request) {
            request.setFollowRedirects(true);
          }
        };
    TestGoogleClient client = new TestGoogleClient.Builder(transport, optIn).build();
    String url = ORIGIN_ROOT + "v1/item";

    HttpResponse response =
        client.getRequestFactory().buildGetRequest(new GenericUrl(url)).execute();
    try {
      assertEquals(200, response.getStatusCode());
    } finally {
      response.disconnect();
    }
    assertEquals(2, transport.requestedUrls.size());
    assertEquals(REDIRECT_TARGET, transport.requestedUrls.get(1));
  }

  @Test
  public void mediaHttpDownloader_doesNotFollowRedirectsByDefault() throws IOException {
    RedirectingTransport transport = new RedirectingTransport(302);
    MediaHttpDownloader downloader = new MediaHttpDownloader(transport, null);
    downloader.setDirectDownloadEnabled(true);
    String url = ORIGIN_ROOT + "download";

    try {
      downloader.download(new GenericUrl(url), new ByteArrayOutputStream());
      fail("Expected HttpResponseException");
    } catch (HttpResponseException expected) {
      assertEquals(302, expected.getStatusCode());
    }
    assertEquals(1, transport.requestedUrls.size());
    assertFalse(transport.requestedUrls.contains(REDIRECT_TARGET));
  }

  @Test
  public void mediaHttpUploader_doesNotFollowRedirectsByDefault() throws IOException {
    RedirectingTransport transport = new RedirectingTransport(307);
    MediaHttpUploader uploader =
        new MediaHttpUploader(ByteArrayContent.fromString("text/plain", "hello"), transport, null);
    uploader.setDirectUploadEnabled(true);
    String url = ORIGIN_ROOT + "upload";

    HttpResponse response = uploader.upload(new GenericUrl(url));
    try {
      assertEquals(307, response.getStatusCode());
    } finally {
      response.disconnect();
    }
    assertEquals(1, transport.requestedUrls.size());
  }

  @Test
  public void batchRequest_doesNotFollowTopLevelRedirectsByDefault() throws IOException {
    RedirectingTransport transport = new RedirectingTransport(302);
    TestGoogleClient client = new TestGoogleClient.Builder(transport, null).build();
    String batchUrl = ORIGIN_ROOT + "batch";
    BatchRequest batch = client.batch().setBatchUrl(new GenericUrl(batchUrl));
    batch.queue(
        client.getRequestFactory().buildGetRequest(new GenericUrl(ORIGIN_ROOT + "v1/item")),
        Void.class,
        Void.class,
        new BatchCallback<Void, Void>() {
          @Override
          public void onSuccess(Void v, HttpHeaders responseHeaders) {}

          @Override
          public void onFailure(Void v, HttpHeaders responseHeaders) {}
        });

    try {
      batch.execute();
      fail("Expected HttpResponseException");
    } catch (HttpResponseException expected) {
      assertEquals(302, expected.getStatusCode());
    }
    assertEquals(Collections.singletonList(batchUrl), transport.requestedUrls);
  }

  @Test
  public void googlePublicKeysManager_doesNotFollowRedirects() throws Exception {
    RedirectingTransport transport = new RedirectingTransport(302);
    String certsUrl = ORIGIN_ROOT + "certs";
    GooglePublicKeysManager manager =
        new GooglePublicKeysManager.Builder(transport, GsonFactory.getDefaultInstance())
            .setPublicCertsEncodedUrl(certsUrl)
            .build();

    try {
      manager.refresh();
      fail("Expected HttpResponseException");
    } catch (HttpResponseException expected) {
      assertEquals(302, expected.getStatusCode());
    }
    assertEquals(Collections.singletonList(certsUrl), transport.requestedUrls);
  }

  @Test
  public void oauth2UtilsRunningOnComputeEngine_doesNotFollowOrRetryRedirects() {
    RedirectingTransport transport = new RedirectingTransport(302);
    SystemEnvironmentProvider env =
        new SystemEnvironmentProvider() {
          @Override
          String getEnv(String name) {
            if ("GCE_METADATA_HOST".equals(name)) {
              return "metadata.example";
            }
            return null;
          }
        };

    assertFalse(OAuth2Utils.runningOnComputeEngine(transport, env));
    assertEquals(Collections.singletonList("http://metadata.example"), transport.requestedUrls);
  }

  @Test
  public void computeCredential_doesNotFollowRedirects() throws IOException {
    RedirectingTransport transport = new RedirectingTransport(302);
    String tokenUrl = ORIGIN_ROOT + "token";
    ComputeCredential credential =
        new ComputeCredential.Builder(transport, GsonFactory.getDefaultInstance())
            .setTokenServerEncodedUrl(tokenUrl)
            .build();

    try {
      credential.refreshToken();
      fail("Expected HttpResponseException");
    } catch (HttpResponseException expected) {
      assertEquals(302, expected.getStatusCode());
    }
    assertEquals(Collections.singletonList(tokenUrl), transport.requestedUrls);
  }
}
