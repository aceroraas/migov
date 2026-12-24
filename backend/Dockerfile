FROM golang:1.26-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY *.go ./
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/relay .

FROM alpine:3.22
RUN apk add --no-cache ca-certificates tzdata \
    && adduser -D -H -u 10001 relay \
    && mkdir -p /data && chown relay:relay /data
USER relay
COPY --from=build /out/relay /usr/local/bin/relay
EXPOSE 8090
VOLUME ["/data"]
ENTRYPOINT ["/usr/local/bin/relay"]
