# Benchmarks

Two questions matter for a service like this one. Does one bad endpoint slow down the others? Does everything arrive if parts of the service die?

## One bad endpoint next to a healthy one

Every event goes to three endpoints of one tenant, 200 events per second for 40 seconds. In the second and third run one endpoint needs 20 seconds for each answer, which is longer than the carrier waits, and another one always answers 500. The third run has no limits for an endpoint or tenant and no breaks.

The time is that of the healthy endpoint: from accepting the event until its answer was there.

| Run | p50 | p95 | p99 | Longest | Deliveries |
| --- | ---: | ---: | ---: | ---: | ---: |
| All endpoints healthy | 16 ms | 80 ms | 212 ms | 319 ms | 8,000 |
| One hangs, one answers 500 | 15 ms | 38 ms | 91 ms | 190 ms | 8,000 |
| The same without limits and breaks | 7,586 ms | 15,102 ms | 15,132 ms | 20,163 ms | 8,000 |

![p99 for each second of the three runs, on a logarithmic scale](images/isolation.svg)

**With the protection, the bad endpoints do not slow down the healthy one.** That the second run is faster than the first is noise and not an effect: the peaks of both are single seconds, on a computer that was doing other work as well. Without the protection the hanging endpoint takes every place in the carrier after ten seconds, and everybody waits for its timeouts.

**These numbers need a computer that has time.** At 200 events per second an endpoint with 20 places must be done with each request in 100 ms, everything included. While another program used three of the processor's cores, that did not always work: in one repetition the p99 was 2.4 seconds with all endpoints healthy, 2.7 seconds with two in trouble, and 16 seconds without the protection. The table is older than the last change below, which writes the health of endpoints apart from the results.

The numbers of each second are in [isolation.csv](../load/isolation.csv).

### What the first measurements found

The first runs did not look like this. With two bad endpoints, half of the messages for the healthy one needed more than 15 seconds. The tests had been green all the time.

| What was wrong | What changed |
| --- | --- |
| Requests waited in line for a Redis that did not answer | Counting has 200 ms and happens in another thread. A test has a Redis that takes connections and stays silent |
| Each result was a transaction of its own and locked the health of its endpoint | Results are written in batches, and health only if it changes |
| The health of an endpoint was written in the transaction of the results, so everybody waited for its row until the disk was done. On a busy computer the healthy endpoint sometimes fell ten seconds behind | It has a short transaction of its own that does not wait for the disk |
| The query that claims deliveries combined all messages of a tenant with them, when the statistics of the planner were old. It took up to 570 ms instead of less than 15 | Rows are looked up one by one, so the planner has no choice |

## Killing everything in turn

50 events per second for 75 seconds. Meanwhile a carrier, the server, RabbitMQ and PostgreSQL are killed with `SIGKILL`, and Redis is stopped, each while deliveries are under way. The company sends an event again until it gets a 202. In the end the list of the company is compared with what the endpoint got.

| | |
| --- | ---: |
| Events that the company was told are accepted | 3,624 |
| Messages in the database | 3,624 |
| Messages that the endpoint got | 3,624 |
| Requests that the endpoint got | 3,634 |

Nothing was lost. Ten messages arrived twice, which is what at least once means. Every pull request runs this test.

## How to repeat it

```sh
load/isolation.sh   # about five minutes, writes load/isolation.csv
python load/graph.py
load/failures.sh    # about two minutes
```

Both start a stack of their own and remove it. In Git Bash on Windows, put `MSYS_NO_PATHCONV=1` in front.

The numbers above are from one computer that ran everything, the load generator too: AMD Ryzen 5 7600 with 12 threads, 15 GB of memory for Docker 29.10, Windows 11. They compare the three runs with each other. They do not say how much the service can take.
