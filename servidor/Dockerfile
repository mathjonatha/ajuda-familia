FROM rust:1-slim AS compilar
WORKDIR /app
COPY Cargo.toml Cargo.lock ./
COPY src ./src
RUN cargo build --release --locked

FROM debian:stable-slim
COPY --from=compilar /app/target/release/ajuda-servidor /usr/local/bin/ajuda-servidor
USER nobody
EXPOSE 8787
CMD ["ajuda-servidor"]
