/*
 * Copyright 2013 The Netty Project
 *
 * The Netty Project licenses this file to you under the Apache License,
 * version 2.0 (the "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at:
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */
package io.netty.handler.codec.http;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderResult;
import io.netty.handler.codec.TooLongFrameException;
import io.netty.util.AsciiString;
import io.netty.util.CharsetUtil;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static io.netty.handler.codec.http.HttpHeaderNames.*;
import static io.netty.handler.codec.http.HttpHeadersTestUtils.of;
import static org.hamcrest.CoreMatchers.instanceOf;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThat;
import static org.junit.Assert.assertTrue;

public class HttpRequestDecoderTest {
    private static final byte[] CONTENT_CRLF_DELIMITERS = createContent("\r\n");
    private static final byte[] CONTENT_LF_DELIMITERS = createContent("\n");
    private static final byte[] CONTENT_MIXED_DELIMITERS = createContent("\r\n", "\n");
    private static final int CONTENT_LENGTH = 8;

    private static byte[] createContent(String... lineDelimiters) {
        String lineDelimiter;
        String lineDelimiter2;
        if (lineDelimiters.length == 2) {
            lineDelimiter = lineDelimiters[0];
            lineDelimiter2 = lineDelimiters[1];
        } else {
            lineDelimiter = lineDelimiters[0];
            lineDelimiter2 = lineDelimiters[0];
        }
        return ("GET /some/path?foo=bar&wibble=eek HTTP/1.1" + "\r\n" +
                "Upgrade: WebSocket" + lineDelimiter2 +
                "Connection: Upgrade" + lineDelimiter +
                "Host: localhost" + lineDelimiter2 +
                "Origin: http://localhost:8080" + lineDelimiter +
                "Sec-WebSocket-Key1: 10  28 8V7 8 48     0" + lineDelimiter2 +
                "Sec-WebSocket-Key2: 8 Xt754O3Q3QW 0   _60" + lineDelimiter +
                "Content-Length: " + CONTENT_LENGTH + lineDelimiter2 +
                "\r\n"  +
                "12345678").getBytes(CharsetUtil.US_ASCII);
    }

    @Test
    public void testDecodeWholeRequestAtOnceCRLFDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_CRLF_DELIMITERS);
    }

    @Test
    public void testDecodeWholeRequestAtOnceLFDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_LF_DELIMITERS);
    }

    @Test
    public void testDecodeWholeRequestAtOnceMixedDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_MIXED_DELIMITERS);
    }

    @Test
    public void testDecodeWholeRequestAtOnceFailesWithLFDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_LF_DELIMITERS, true, true);
    }

    @Test
    public void testDecodeWholeRequestAtOnceFailsWithMixedDelimiters() {
        testDecodeWholeRequestAtOnce(CONTENT_MIXED_DELIMITERS, true, true);
    }

    @Test
    public void testDecodeWholeRequestAtOnceFailsWithLFDelimitersByDefault() {
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(CONTENT_LF_DELIMITERS)));
        HttpRequest req = channel.readInbound();
        assertNotNull(req);
        assertTrue(req.decoderResult().isFailure());
        assertThat(req.decoderResult().cause(), instanceOf(InvalidLineSeparatorException.class));
        assertFalse(channel.finish());
        assertNull(channel.readInbound());
    }

    private static void testDecodeWholeRequestAtOnce(byte[] content) {
        testDecodeWholeRequestAtOnce(content, false, false);
    }

    private static void testDecodeWholeRequestAtOnce(byte[] content, boolean strictLineParsing,
                                                     boolean expectFailure) {
        EmbeddedChannel channel = new EmbeddedChannel(
                new HttpRequestDecoder(strictLineParsing));
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(content)));
        HttpRequest req = channel.readInbound();
        assertNotNull(req);
        if (expectFailure) {
            assertTrue(req.decoderResult().isFailure());
            assertThat(req.decoderResult().cause(), instanceOf(InvalidLineSeparatorException.class));
        } else {
            assertFalse(req.decoderResult().isFailure());
            checkHeaders(req.headers());
            LastHttpContent c = channel.readInbound();
            assertEquals(CONTENT_LENGTH, c.content().readableBytes());
            assertEquals(
                    Unpooled.wrappedBuffer(content, content.length - CONTENT_LENGTH, CONTENT_LENGTH),
                    c.content().readSlice(CONTENT_LENGTH));
            c.release();
        }

        assertFalse(channel.finish());
        assertNull(channel.readInbound());
    }

    private static void checkHeaders(HttpHeaders headers) {
        assertEquals(7, headers.names().size());
        checkHeader(headers, "Upgrade", "WebSocket");
        checkHeader(headers, "Connection", "Upgrade");
        checkHeader(headers, "Host", "localhost");
        checkHeader(headers, "Origin", "http://localhost:8080");
        checkHeader(headers, "Sec-WebSocket-Key1", "10  28 8V7 8 48     0");
        checkHeader(headers, "Sec-WebSocket-Key2", "8 Xt754O3Q3QW 0   _60");
        checkHeader(headers, "Content-Length", String.valueOf(CONTENT_LENGTH));
    }

    private static void checkHeader(HttpHeaders headers, String name, String value) {
        List<String> header1 = headers.getAll(of(name));
        assertEquals(1, header1.size());
        assertEquals(value, header1.get(0));
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsCRLFDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_CRLF_DELIMITERS, true, false);
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsLFDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_LF_DELIMITERS, false, false);
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsMixedDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_MIXED_DELIMITERS, false, false);
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsFailsWithLFDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_LF_DELIMITERS, true, true);
    }

    @Test
    public void testDecodeWholeRequestInMultipleStepsFailsWithMixedDelimiters() {
        testDecodeWholeRequestInMultipleSteps(CONTENT_MIXED_DELIMITERS, true, true);
    }

    private static void testDecodeWholeRequestInMultipleSteps(
            byte[] content, boolean strictLineParsing, boolean expectFailure) {
        for (int i = 1; i < content.length; i++) {
            testDecodeWholeRequestInMultipleSteps(content, i, strictLineParsing, expectFailure);
        }
    }

    private static void testDecodeWholeRequestInMultipleSteps(
            byte[] content, int fragmentSize, boolean strictLineParsing, boolean expectFailure) {
        EmbeddedChannel channel = new EmbeddedChannel(
                new HttpRequestDecoder(strictLineParsing));
        int headerLength = content.length - CONTENT_LENGTH;

        // split up the header
        for (int a = 0; a < headerLength;) {
            int amount = fragmentSize;
            if (a + amount > headerLength) {
                amount = headerLength -  a;
            }

            // if header is done it should produce a HttpRequest
            channel.writeInbound(Unpooled.copiedBuffer(content, a, amount));
            a += amount;
        }

        for (int i = CONTENT_LENGTH; i > 0; i --) {
            // Should produce HttpContent
            channel.writeInbound(Unpooled.copiedBuffer(content, content.length - i, 1));
        }

        HttpRequest req = channel.readInbound();
        assertNotNull(req);
        if (expectFailure) {
            assertTrue(req.decoderResult().isFailure());
            assertThat(req.decoderResult().cause(), instanceOf(InvalidLineSeparatorException.class));
            return; // No more messages will be produced.
        }
        assertFalse(req.decoderResult().isFailure());
        checkHeaders(req.headers());

        for (int i = CONTENT_LENGTH; i > 1; i --) {
            HttpContent c = channel.readInbound();
            assertEquals(1, c.content().readableBytes());
            assertEquals(content[content.length - i], c.content().readByte());
            c.release();
        }

        LastHttpContent c = channel.readInbound();
        assertEquals(1, c.content().readableBytes());
        assertEquals(content[content.length - 1], c.content().readByte());
        c.release();

        assertFalse(channel.finish());
        assertNull(channel.readInbound());
    }

    @Test
    public void testMultiLineHeader() {
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        String crlf = "\r\n";
        String request =  "GET /some/path HTTP/1.1" + crlf +
                "Host: localhost" + crlf +
                "MyTestHeader: part1" + crlf +
                "              newLinePart2" + crlf +
                "MyTestHeader2: part21" + crlf +
                "\t            newLinePart22"
                + crlf + crlf;
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(request, CharsetUtil.US_ASCII)));
        HttpRequest req = channel.readInbound();
        assertEquals("part1 newLinePart2", req.headers().get(of("MyTestHeader")));
        assertEquals("part21 newLinePart22", req.headers().get(of("MyTestHeader2")));

        LastHttpContent c = channel.readInbound();
        c.release();

        assertFalse(channel.finish());
        assertNull(channel.readInbound());
    }

    @Test
    public void testEmptyHeaderValue() {
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        String crlf = "\r\n";
        String request =  "GET /some/path HTTP/1.1" + crlf +
                "Host: localhost" + crlf +
                "EmptyHeader:" + crlf + crlf;
        channel.writeInbound(Unpooled.copiedBuffer(request, CharsetUtil.US_ASCII));
        HttpRequest req = channel.readInbound();
        assertEquals("", req.headers().get(of("EmptyHeader")));
    }

    @Test
    public void test100Continue() {
        HttpRequestDecoder decoder = new HttpRequestDecoder();
        EmbeddedChannel channel = new EmbeddedChannel(decoder);
        String oversized =
                "PUT /file HTTP/1.1\r\n" +
                "Expect: 100-continue\r\n" +
                "Content-Length: 1048576000\r\n\r\n";

        channel.writeInbound(Unpooled.copiedBuffer(oversized, CharsetUtil.US_ASCII));
        assertThat(channel.readInbound(), is(instanceOf(HttpRequest.class)));

        // At this point, we assume that we sent '413 Entity Too Large' to the peer without closing the connection
        // so that the client can try again.
        decoder.reset();

        String query = "GET /max-file-size HTTP/1.1\r\n\r\n";
        channel.writeInbound(Unpooled.copiedBuffer(query, CharsetUtil.US_ASCII));
        assertThat(channel.readInbound(), is(instanceOf(HttpRequest.class)));
        assertThat(channel.readInbound(), is(instanceOf(LastHttpContent.class)));

        assertThat(channel.finish(), is(false));
    }

    @Test
    public void test100ContinueWithBadClient() {
        HttpRequestDecoder decoder = new HttpRequestDecoder();
        EmbeddedChannel channel = new EmbeddedChannel(decoder);
        String oversized =
                "PUT /file HTTP/1.1\r\n" +
                "Expect: 100-continue\r\n" +
                "Content-Length: 1048576000\r\n\r\n" +
                "WAY_TOO_LARGE_DATA_BEGINS";

        channel.writeInbound(Unpooled.copiedBuffer(oversized, CharsetUtil.US_ASCII));
        assertThat(channel.readInbound(), is(instanceOf(HttpRequest.class)));

        HttpContent prematureData = channel.readInbound();
        prematureData.release();

        assertThat(channel.readInbound(), is(nullValue()));

        // At this point, we assume that we sent '413 Entity Too Large' to the peer without closing the connection
        // so that the client can try again.
        decoder.reset();

        String query = "GET /max-file-size HTTP/1.1\r\n\r\n";
        channel.writeInbound(Unpooled.copiedBuffer(query, CharsetUtil.US_ASCII));
        assertThat(channel.readInbound(), is(instanceOf(HttpRequest.class)));
        assertThat(channel.readInbound(), is(instanceOf(LastHttpContent.class)));

        assertThat(channel.finish(), is(false));
    }

    @Test
    public void testMessagesSplitBetweenMultipleBuffers() {
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        String crlf = "\r\n";
        String str1 = "GET /some/path HTTP/1.1" + crlf +
                "Host: localhost1" + crlf + crlf +
                "GET /some/other/path HTTP/1.0" + crlf +
                "Hos";
        String str2 = "t: localhost2" + crlf +
                "content-length: 0" + crlf + crlf;
        channel.writeInbound(Unpooled.copiedBuffer(str1, CharsetUtil.US_ASCII));
        HttpRequest req = channel.readInbound();
        assertEquals(HttpVersion.HTTP_1_1, req.protocolVersion());
        assertEquals("/some/path", req.uri());
        assertEquals(1, req.headers().size());
        assertTrue(AsciiString.contentEqualsIgnoreCase("localhost1", req.headers().get(HOST)));
        LastHttpContent cnt = channel.readInbound();
        cnt.release();

        channel.writeInbound(Unpooled.copiedBuffer(str2, CharsetUtil.US_ASCII));
        req = channel.readInbound();
        assertEquals(HttpVersion.HTTP_1_0, req.protocolVersion());
        assertEquals("/some/other/path", req.uri());
        assertEquals(2, req.headers().size());
        assertTrue(AsciiString.contentEqualsIgnoreCase("localhost2", req.headers().get(HOST)));
        assertTrue(AsciiString.contentEqualsIgnoreCase("0", req.headers().get(HttpHeaderNames.CONTENT_LENGTH)));
        cnt = channel.readInbound();
        cnt.release();
        assertFalse(channel.finishAndReleaseAll());
    }

    @Test
    public void testNonCrlfControlBytesPrecedingRequestLineAreRejected() {
        // RFC 9112 §2.2: servers SHOULD ignore "at least one empty line (CRLF)" before the
        // request-line.  Non-CRLF control bytes are not part of this robustness allowance
        // and must not be silently swallowed.
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());

        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(0x00);   // NUL  — not an empty CRLF line
        buf.writeByte(0x01);   // SOH  — not an empty CRLF line
        buf.writeCharSequence(
                "GET / HTTP/1.1\r\nHost: example.com\r\n\r\n",
                CharsetUtil.US_ASCII);

        channel.writeInbound(buf);
        HttpRequest req = channel.readInbound();

        DecoderResult decoderResult = req.decoderResult();
        assertTrue("Non-CRLF control bytes before the request-line must not be silently skipped",
                decoderResult.isFailure());
        assertThat(decoderResult.cause(), instanceOf(InvalidLineSeparatorException.class));

        assertFalse(channel.finish());
    }

    @Test
    public void testNonCrlfControlBytesAfterEmptyLinesPrecedingRequestLineAreRejected() {
        // The empty CRLF lines and the control byte arrive in separate reads.
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertFalse(channel.writeInbound(Unpooled.copiedBuffer("\r\n\r\n", CharsetUtil.US_ASCII)));
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(
                "\tGET / HTTP/1.1\r\nHost: example.com\r\n\r\n", CharsetUtil.US_ASCII)));
        HttpRequest req = channel.readInbound();
        assertTrue(req.decoderResult().isFailure());
        assertThat(req.decoderResult().cause(), instanceOf(InvalidLineSeparatorException.class));
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testNonCrlfControlBytesPrecedingPipelinedRequestLineAreRejected() {
        // A control byte smuggled in front of a pipelined request must not be silently dropped.
        String requestStr = "GET /first HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n" +
                "\u000bGET /second HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest first = channel.readInbound();
        assertFalse(first.decoderResult().isFailure());
        assertEquals("/first", first.uri());
        LastHttpContent last = channel.readInbound();
        assertFalse(last.decoderResult().isFailure());
        last.release();
        HttpRequest second = channel.readInbound();
        assertTrue(second.decoderResult().isFailure());
        assertThat(second.decoderResult().cause(), instanceOf(InvalidLineSeparatorException.class));
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testEmptyLinesPrecedingRequestLineAreIgnored() {
        String requestStr = "\r\n\r\n" +
                "GET /some/path HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest req = channel.readInbound();
        assertFalse(req.decoderResult().isFailure());
        assertEquals("/some/path", req.uri());
        assertEquals("example.com", req.headers().get(HOST));
        LastHttpContent last = channel.readInbound();
        assertFalse(last.decoderResult().isFailure());
        last.release();
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testControlBytesPrecedingRequestLineIgnoredWithoutStrictLineParsing() {
        String requestStr = "\u0000\u0001\t \r\n" +
                "GET /some/path HTTP/1.1\r\n" +
                "Host: example.com\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(
                new HttpRequestDecoder(false));
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest req = channel.readInbound();
        assertFalse(req.decoderResult().isFailure());
        assertEquals("/some/path", req.uri());
        LastHttpContent last = channel.readInbound();
        assertFalse(last.decoderResult().isFailure());
        last.release();
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testTooLargeInitialLine() {
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder(10, 1024, 1024));
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Host: localhost1\r\n\r\n";

        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertTrue(request.decoderResult().isFailure());
        assertTrue(request.decoderResult().cause() instanceof TooLongFrameException);
        assertFalse(channel.finish());
    }

    @Test
    public void testTooLargeHeaders() {
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder(1024, 10, 1024));
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Host: localhost1\r\n\r\n";

        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertTrue(request.decoderResult().isFailure());
        assertTrue(request.decoderResult().cause() instanceof TooLongFrameException);
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectImproperlyTerminatedChunkExtensions() throws Exception {
        // See full explanation: https://w4ke.info/2025/06/18/funky-chunks.html
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "2;\n" + // Chunk size followed by illegal single newline (not preceded by carraige return)
                "xx\r\n" +
                "45\r\n" +
                "0\r\n\r\n" +
                "GET /two HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure()); // We parse the headers just fine.
        assertTrue(request.headers().names().contains("Transfer-Encoding"));
        assertTrue(request.headers().contains("Transfer-Encoding", "chunked", false));
        HttpContent content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertTrue(decoderResult.isFailure()); // But parsing the chunk must fail.
        assertThat(decoderResult.cause(), instanceOf(InvalidChunkExtensionException.class));
        content.release();
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectImproperlyTerminatedChunkExtensionsEvenWithoutStrictLineParsing() throws Exception {
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "2;\n" + // Chunk size followed by illegal single newline (not preceded by carraige return)
                "xx\r\n" +
                "45\r\n" +
                "0\r\n\r\n" +
                "GET /two HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(
                new HttpRequestDecoder(false));
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure());
        HttpContent content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertTrue(decoderResult.isFailure());
        assertThat(decoderResult.cause(), instanceOf(InvalidChunkExtensionException.class));
        content.release();
        // The smuggled request must not be decoded.
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectBareCarriageReturnInChunkSizeLine() throws Exception {
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "2\r5\r\n" + // Bare CR inside the chunk size line.
                "xx\r\n" +
                "0\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure());
        HttpContent content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertTrue(decoderResult.isFailure());
        assertThat(decoderResult.cause(), instanceOf(InvalidChunkExtensionException.class));
        content.release();
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectImproperlyTerminatedChunkBodies() throws Exception {
        // See full explanation: https://w4ke.info/2025/06/18/funky-chunks.html
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "5\r\n" +
                "AAAAAXX" + // Chunk body contains extra (XX) bytes, and no CRLF terminator.
                "45\r\n" +
                "0\r\n" +
                "GET /two HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure()); // We parse the headers just fine.
        assertTrue(request.headers().names().contains("Transfer-Encoding"));
        assertTrue(request.headers().contains("Transfer-Encoding", "chunked", false));
        HttpContent content = channel.readInbound();
        assertFalse(content.decoderResult().isFailure()); // We parse the content promised by the chunk length.
        content.release();

        content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertTrue(decoderResult.isFailure()); // But then parsing the chunk delimiter must fail.
        assertThat(decoderResult.cause(), instanceOf(InvalidChunkTerminationException.class));
        content.release();
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectChunkBodiesTerminatedByLoneLineFeed() throws Exception {
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "5\r\n" +
                "AAAAA\n" + // Chunk body terminated by a lone LF instead of CR LF.
                "0\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure());
        HttpContent content = channel.readInbound();
        assertFalse(content.decoderResult().isFailure());
        assertEquals("AAAAA", content.content().toString(CharsetUtil.US_ASCII));
        content.release();

        content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertTrue(decoderResult.isFailure());
        assertThat(decoderResult.cause(), instanceOf(InvalidChunkTerminationException.class));
        content.release();
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void mustParsedChunkExtensionsWithQuotedStrings() throws Exception {
        // See full explanation: https://w4ke.info/2025/10/29/funky-chunks-2.html
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1;a=\" ;\t\"\r\n" + // chunk extension quote end
                "Y\r\n" +
                "0\r\n" +
                "\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure()); // We parse the headers just fine.
        assertTrue(request.headers().names().contains("Transfer-Encoding"));
        assertTrue(request.headers().contains("Transfer-Encoding", "chunked", false));
        HttpContent content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertFalse(decoderResult.isFailure()); // And we parse the chunk.
        content.release();
        LastHttpContent last = channel.readInbound();
        assertEquals(0, last.content().readableBytes());
        last.release();
        assertFalse(channel.finish()); // And there are no other chunks parsed.
    }

    @Test
    public void mustRejectChunkExtensionsWithLineBreaksInQuotedStrings() throws Exception {
        // See full explanation: https://w4ke.info/2025/10/29/funky-chunks-2.html
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1;a=\"\r\n" + // chunk extension quote start
                "X\r\n" +
                "0\r\n\r\n" +
                "GET /two HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "\"\r\n" + // chunk extension quote end
                "Y\r\n" +
                "0\r\n" +
                "\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure()); // We parse the headers just fine.
        assertTrue(request.headers().names().contains("Transfer-Encoding"));
        assertTrue(request.headers().contains("Transfer-Encoding", "chunked", false));
        HttpContent content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertTrue(decoderResult.isFailure()); // Chunk extension is not allowed to contain line breaks.
        assertThat(decoderResult.cause(), instanceOf(InvalidChunkExtensionException.class));
        content.release();
        assertFalse(channel.finish()); // And there are no other chunks parsed.
    }

    @Test
    public void mustParseChunkExtensionsWithQuotedStringsAndEscapes() throws Exception {
        // See full explanation: https://w4ke.info/2025/10/29/funky-chunks-2.html
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1;a=\" \\\";\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure()); // We parse the headers just fine.
        assertTrue(request.headers().names().contains("Transfer-Encoding"));
        assertTrue(request.headers().contains("Transfer-Encoding", "chunked", false));
        HttpContent content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertFalse(decoderResult.isFailure()); // And we parse the chunk.
        content.release();
        LastHttpContent last = channel.readInbound();
        assertEquals(0, last.content().readableBytes());
        last.release();
        assertFalse(channel.finish()); // And there are no other chunks parsed.
    }

    @Test
    public void mustParseMultipleChunkExtensionsWithTokenValues() throws Exception {
        // Regression: the old Match-based state machine had ';' (0x3B) missing from the
        // exclusion set in ChunkExtValToken, so ';' was treated as a token character
        // instead of starting a new extension.  This caused valid multi-extension lines
        // like ";name1=val1;name2=val2" to be rejected with InvalidChunkExtensionException.
        String requestStr = "GET / HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1;name1=val1;name2=val2\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure());
        HttpContent content = channel.readInbound();
        if (content.decoderResult().isFailure()) {
            content.decoderResult().cause().printStackTrace();
        }
        assertFalse(content.decoderResult().isFailure()); // Must accept valid multi-extension token values.
        content.release();
        LastHttpContent last = channel.readInbound();
        assertEquals(0, last.content().readableBytes());
        last.release();
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectChunkExtensionsWithEscapedLineBreakInQuotedStrings() throws Exception {
        // See full explanation: https://w4ke.info/2025/10/29/funky-chunks-2.html
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1;a=\" \\\n;\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure()); // We parse the headers just fine.
        assertTrue(request.headers().names().contains("Transfer-Encoding"));
        assertTrue(request.headers().contains("Transfer-Encoding", "chunked", false));
        HttpContent content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertTrue(decoderResult.isFailure()); // Chunk extension is not allowed to contain line breaks.
        assertThat(decoderResult.cause(), instanceOf(InvalidChunkExtensionException.class));
        content.release();
        assertFalse(channel.finish()); // And there are no other chunks parsed.
    }

    @Test
    public void mustRejectChunkExtensionsWithEscapedCarriageReturnInQuotedStrings() throws Exception {
        // See full explanation: https://w4ke.info/2025/10/29/funky-chunks-2.html
        String requestStr = "GET /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1;a=\" \\\r;\t\"\r\n" +
                "Y\r\n" +
                "0\r\n" +
                "\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure()); // We parse the headers just fine.
        assertTrue(request.headers().names().contains("Transfer-Encoding"));
        assertTrue(request.headers().contains("Transfer-Encoding", "chunked", false));
        HttpContent content = channel.readInbound();
        DecoderResult decoderResult = content.decoderResult();
        assertTrue(decoderResult.isFailure()); // Chunk extension is not allowed to contain carraige return.
        assertThat(decoderResult.cause(), instanceOf(InvalidChunkExtensionException.class));
        content.release();
        assertFalse(channel.finish()); // And there are no other chunks parsed.
    }

    @Test
    public void lineLengthRestrictionMustNotApplyToChunkContents() throws Exception {
        char[] chars = new char[10000];
        Arrays.fill(chars, 'a');
        String requestContent = new String(chars);
        String requestStr = "POST /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                Integer.toHexString(chars.length) + "\r\n" +
                requestContent + "\r\n" +
                "0\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure()); // We parse the headers just fine.
        assertTrue(request.headers().names().contains("Transfer-Encoding"));
        assertTrue(request.headers().contains("Transfer-Encoding", "chunked", false));
        int contentLength = 0;
        HttpContent content;
        do {
            content = channel.readInbound();
            DecoderResult decoderResult = content.decoderResult();
            if (decoderResult.cause() != null) {
                throw new Exception(decoderResult.cause());
            }
            assertFalse(decoderResult.isFailure()); // And we parse the chunk.
            contentLength += content.content().readableBytes();
            content.release();
        } while (!(content instanceof LastHttpContent));
        assertEquals(chars.length, contentLength);
        assertFalse(channel.finish()); // And there are no other chunks parsed.
    }

    @Test
    public void mustRejectChunkSizeWithNonHexadecimalCharacters() throws Exception {
        String requestStr = "POST /one HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "\r\n" +
                "test\r\n\r\n" + // chunk extension quote start
                "\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure()); // We parse the headers
        HttpContent content = channel.readInbound();
        assertTrue(content.decoderResult().isFailure());
        assertThat(content.decoderResult().cause(), instanceOf(NumberFormatException.class));
        assertFalse(channel.finish());
    }

    @Test
    public void testChunkDelimiterSplitAcrossBuffers() {
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer("POST / HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1\r\n" +
                "a", CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure());
        HttpContent content = channel.readInbound();
        assertFalse(content.decoderResult().isFailure());
        assertEquals("a", content.content().toString(CharsetUtil.US_ASCII));
        content.release();

        assertFalse(channel.writeInbound(Unpooled.copiedBuffer("\r", CharsetUtil.US_ASCII)));
        assertFalse(channel.writeInbound(Unpooled.copiedBuffer("\n", CharsetUtil.US_ASCII)));
        assertFalse(channel.writeInbound(Unpooled.copiedBuffer("0\r", CharsetUtil.US_ASCII)));
        assertFalse(channel.writeInbound(Unpooled.copiedBuffer("\n\r", CharsetUtil.US_ASCII)));
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer("\n", CharsetUtil.US_ASCII)));
        LastHttpContent last = channel.readInbound();
        assertFalse(last.decoderResult().isFailure());
        last.release();
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectLoneLineFeedInHeaders() {
        // A lone LF must not be accepted as a header line separator, as other parsers may treat it as part of
        // the header value, and hence disagree on where the headers (and thus the message body) begin.
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "X-Foo: bar\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "0\r\n\r\n" +
                "GET /smuggled HTTP/1.1\r\n" +
                "Host: localhost\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertTrue(request.decoderResult().isFailure());
        assertThat(request.decoderResult().cause(), instanceOf(InvalidLineSeparatorException.class));
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectLoneLineFeedInInitialLine() {
        String requestStr = "GET /some/path HTTP/1.1\n" +
                "Host: localhost\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertTrue(request.decoderResult().isFailure());
        assertThat(request.decoderResult().cause(), instanceOf(InvalidLineSeparatorException.class));
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectBareCarriageReturnInHeaders() {
        // A bare CR must not be silently dropped, as that would turn "chunk\red" into "chunked".
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunk\red\r\n" +
                "Content-Length: 5\r\n\r\n" +
                "0\r\n\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertTrue(request.decoderResult().isFailure());
        assertThat(request.decoderResult().cause(), instanceOf(InvalidLineSeparatorException.class));
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void mustRejectLoneLineFeedInTrailers() {
        String requestStr = "POST / HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "1\r\n" +
                "a\r\n" +
                "0\r\n" +
                "X-Trailer: foo\n" +
                "\r\n";
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure());
        HttpContent content = channel.readInbound();
        assertFalse(content.decoderResult().isFailure());
        content.release();
        LastHttpContent last = channel.readInbound();
        assertTrue(last.decoderResult().isFailure());
        assertThat(last.decoderResult().cause(), instanceOf(InvalidLineSeparatorException.class));
        last.release();
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testLoneLineFeedAcceptedWithoutStrictLineParsing() {
        String requestStr = "GET /some/path HTTP/1.1\n" +
                "Host: localhost\n" +
                "Transfer-Encoding: chunked\n\n" +
                "1\r\n" +
                "a\r\n" +
                "0\r\n" +
                "X-Trailer: foo\n" +
                "\n";
        EmbeddedChannel channel = new EmbeddedChannel(
                new HttpRequestDecoder(false));
        assertTrue(channel.writeInbound(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII)));
        HttpRequest request = channel.readInbound();
        assertFalse(request.decoderResult().isFailure());
        assertEquals("/some/path", request.uri());
        assertEquals("localhost", request.headers().get(HOST));
        HttpContent content = channel.readInbound();
        assertFalse(content.decoderResult().isFailure());
        assertEquals("a", content.content().toString(CharsetUtil.US_ASCII));
        content.release();
        LastHttpContent last = channel.readInbound();
        assertFalse(last.decoderResult().isFailure());
        assertEquals("foo", last.trailingHeaders().get("X-Trailer"));
        last.release();
        assertNull(channel.readInbound());
        assertFalse(channel.finish());
    }

    @Test
    public void testHeaderNameStartsWithControlChar1c() {
        testHeaderNameStartsWithControlChar(0x1c);
    }

    @Test
    public void testHeaderNameStartsWithControlChar1d() {
        testHeaderNameStartsWithControlChar(0x1d);
    }

    @Test
    public void testHeaderNameStartsWithControlChar1e() {
        testHeaderNameStartsWithControlChar(0x1e);
    }

    @Test
    public void testHeaderNameStartsWithControlChar1f() {
        testHeaderNameStartsWithControlChar(0x1f);
    }

    @Test
    public void testHeaderNameStartsWithControlChar0c() {
        testHeaderNameStartsWithControlChar(0x0c);
    }

    private void testHeaderNameStartsWithControlChar(int controlChar) {
        ByteBuf requestBuffer = Unpooled.buffer();
        requestBuffer.writeCharSequence("GET /some/path HTTP/1.1\r\n" +
                "Host: netty.io\r\n", CharsetUtil.US_ASCII);
        requestBuffer.writeByte(controlChar);
        requestBuffer.writeCharSequence("Transfer-Encoding: chunked\r\n\r\n", CharsetUtil.US_ASCII);
        testInvalidHeaders0(requestBuffer);
    }

    @Test
    public void testHeaderNameEndsWithControlChar1c() {
        testHeaderNameEndsWithControlChar(0x1c);
    }

    @Test
    public void testHeaderNameEndsWithControlChar1d() {
        testHeaderNameEndsWithControlChar(0x1d);
    }

    @Test
    public void testHeaderNameEndsWithControlChar1e() {
        testHeaderNameEndsWithControlChar(0x1e);
    }

    @Test
    public void testHeaderNameEndsWithControlChar1f() {
        testHeaderNameEndsWithControlChar(0x1f);
    }

    @Test
    public void testHeaderNameEndsWithControlChar0c() {
        testHeaderNameEndsWithControlChar(0x0c);
    }

    private void testHeaderNameEndsWithControlChar(int controlChar) {
        ByteBuf requestBuffer = Unpooled.buffer();
        requestBuffer.writeCharSequence("GET /some/path HTTP/1.1\r\n" +
                "Host: netty.io\r\n", CharsetUtil.US_ASCII);
        requestBuffer.writeCharSequence("Transfer-Encoding", CharsetUtil.US_ASCII);
        requestBuffer.writeByte(controlChar);
        requestBuffer.writeCharSequence(": chunked\r\n\r\n", CharsetUtil.US_ASCII);
        testInvalidHeaders0(requestBuffer);
    }

    @Test
    public void testHeaderValueStartsWithControlChar() {
        int[] controlChars = { 0x0b, 0x0c, 0x1c, 0x1d, 0x1e, 0x1f };
        for (int controlChar : controlChars) {
            ByteBuf requestBuffer = Unpooled.buffer();
            requestBuffer.writeCharSequence("GET /some/path HTTP/1.1\r\n" +
                    "Host: netty.io\r\n", CharsetUtil.US_ASCII);
            requestBuffer.writeCharSequence("Transfer-Encoding:", CharsetUtil.US_ASCII);
            requestBuffer.writeByte(controlChar);
            requestBuffer.writeCharSequence("chunked\r\n\r\n", CharsetUtil.US_ASCII);
            testInvalidHeaders0(requestBuffer);
        }
    }

    @Test
    public void testWhitespace() {
        String requestStr = "GET /some/path HTTP/1.1\r\n" +
                "Transfer-Encoding : chunked\r\n" +
                "Host: netty.io\r\n\r\n";
        testInvalidHeaders0(requestStr);
    }

    private static void testInvalidHeaders0(String requestStr) {
        testInvalidHeaders0(Unpooled.copiedBuffer(requestStr, CharsetUtil.US_ASCII));
    }

    private static void testInvalidHeaders0(ByteBuf requestBuffer) {
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestDecoder());
        assertTrue(channel.writeInbound(requestBuffer));
        HttpRequest request = channel.readInbound();
        assertThat(request.decoderResult().cause(), instanceOf(IllegalArgumentException.class));
        assertTrue(request.decoderResult().isFailure());
        assertFalse(channel.finish());
    }
}
